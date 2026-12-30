// The worker's own state and its hands on the phone. Only the worker comes here, so it needs no lock.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.AlertChannel

/** Time since boot, and the wait between two looks at what Android lists. */
interface AlertClock {
    fun now(): Long

    fun pause(ms: Long)

    /** Ends the pause under way, or the next one if none is: there is new work. */
    fun wake() {}
}

/** What a failing call to Android, the store or a file leaves. An error is not caught here. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Any failure of the phone's counts the same.
internal inline fun <T> quietly(
    otherwise: T,
    work: () -> T,
): T =
    try {
        work()
    } catch (e: Exception) {
        otherwise
    }

internal enum class Kind { ORDINARY, CODE, LAST_COPY, PROBLEM, HEADER, SUMMARY, FOREIGN }

private val PROBLEM_PREFIXES = ProblemKind.entries.map { "${it.name}:" }
private const val ROW_FIELDS = 3

/** The message an alert's tag stands for, when it is one whose alerting is noted. */
internal fun markedKey(tag: String): AlertKey? {
    val fields = tag.split(':')
    val kind = MessageKind.entries.firstOrNull { it.name == fields[0] }
    val id = fields.getOrNull(1)
    val date = fields.getOrNull(2)?.toLongOrNull()
    return when {
        fields.size == 2 && fields[0] == "HELD" -> {
            AlertKey.Held(fields[1])
        }

        fields.size == ROW_FIELDS && kind != null && date != null -> {
            id?.toLongOrNull()?.let { AlertKey.Row(MessageRef(kind, it), date) }
        }

        else -> {
            null
        }
    }
}

internal fun isMessage(tag: String) = markedKey(tag) != null

internal fun kindOf(
    tag: String?,
    isCode: Boolean,
): Kind =
    when {
        tag == null -> Kind.FOREIGN
        tag == SUMMARY_TAG -> Kind.SUMMARY
        tag.startsWith(HEADER_PREFIX) -> Kind.HEADER
        tag.startsWith("LAST:") -> Kind.LAST_COPY
        PROBLEM_PREFIXES.any(tag::startsWith) -> Kind.PROBLEM
        markedKey(tag) == null -> Kind.FOREIGN
        isCode -> Kind.CODE
        else -> Kind.ORDINARY
    }

/** A clear code word puts a message on the codes channel too. */
internal fun NewAlert.kind(): Kind =
    kindOf(key.tag, channel == AlertChannel.CODES || codes?.codes?.isNotEmpty() == true)

/**
 * Which of two alerts is newer. One received by this process is newer than any that was not, whatever the
 * phone's clock says; those go by when they were received, all others by message time.
 */
internal data class Rank(
    val receivedElapsedMs: Long?,
    val listDateMs: Long,
    val postedAt: Long = 0,
) : Comparable<Rank> {
    override fun compareTo(other: Rank): Int =
        compareValuesBy(
            this,
            other,
            { it.receivedElapsedMs != null },
            { it.receivedElapsedMs ?: 0 },
            { it.listDateMs },
            { it.postedAt },
        )
}

/** A message alert, a last copy or a problem handed to Android and not yet seen in its list as it should be. */
internal class Item(
    var posting: Posting,
    val kind: Kind,
    val rank: Rank,
) {
    val tag get() = posting.tag
    val dones = mutableListOf<(AlertEnd) -> Unit>()

    /** Android was sure to drop it: no place was left. */
    var isDropped = false

    /** A code found late: it is to sound also in place of the alert that was not one. */
    var soundsAgain = false

    /** New content for one already dealt with: nothing is noted or counted for it. */
    var isUpdate = false

    /** A cancel of the worker's may have taken it down, so it is owed to Android again, quietly. */
    var isCancelled = false

    /** It has made its noise, or would make it twice: posted again without one. */
    var isQuiet = false
    var posts = 1
    var postedAt = 0L

    /** Since when every look has missed it, and the last of those looks. */
    var missedSince: Long? = null
    var lookedAt = 0L
}

@Suppress("TooManyFunctions", "LongParameterList") // The one place that touches the phone, but for the summary file.
internal class Desk(
    private val port: ShownAlerts,
    private val marks: SeenMarks,
    val board: Board,
    val clock: AlertClock,
    val limit: Int,
) {
    val notes = Notes(this)
    val waiting = LinkedHashMap<String, Item>()

    /** Giving way: tag to chat group. Cancelled once the summary that counts it is listed. */
    val leaving = LinkedHashMap<String, String?>()

    /** Given up and perhaps still on its way. */
    val late = mutableSetOf<String>()

    /** When each alert of this process was received. */
    val received = mutableMapOf<String, Long>()

    /** Messages posted to make no sound: one of these that gives way uncounted has never sounded. */
    val silent = mutableSetOf<String>()

    /** The chat of each group, for its header. */
    val chats = mutableMapOf<String, String>()

    /** Cancelled and perhaps still listed for a moment. */
    val cancelled = mutableSetOf<String>()

    /** Posted by a caller while the worker cancelled the same tag: which came first is not known. */
    val crossed = mutableSetOf<String>()

    /** A caller handed a code over while the worker posted the older content: the code has been heard. */
    val overtaken = mutableSetOf<String>()

    /** The list as looked at for this step, less what was cancelled since. */
    val view = mutableListOf<Shown>()
    var isViewed = false
        private set
    var isSummaryAllowed = false

    private val finished = mutableListOf<Pair<AlertEnd, (AlertEnd) -> Unit>>()

    fun stamp(): Long = board.stamp(clock.now())

    fun look() {
        view.clear()
        val listed = quietly(null) { port.list() }
        isViewed = listed != null
        if (listed == null) return
        cancelled.retainAll(listed.mapNotNull { it.tag }.toSet())
        view.addAll(listed.filter { it.tag !in cancelled })
    }

    fun listed(tag: String) = view.firstOrNull { it.tag == tag }

    fun rank(shown: Shown) = Rank(received[shown.tag], shown.listDateMs, shown.postedAt)

    fun allowed(posting: Posting): Boolean = quietly(false) { port.allowed(posting) }

    /**
     * True when [item] was removed or dismissed: it is answered and cancelled here, and not to be kept. Its
     * command may have come in before the one that brought the item.
     */
    fun forsake(item: Item): Boolean {
        if (!board.isUnwanted(item.tag)) return false
        if (board.isDismissed(item.tag)) {
            notes.owe(item.tag, item.rank, item.dones)
        } else {
            finish(item.dones, AlertEnd.NOT_SHOWING)
        }
        waiting.remove(item.tag)
        cancel(item.tag)
        return true
    }

    fun post(posting: Posting) {
        cancelled.remove(posting.tag)
        quietly(Unit) { port.post(posting) }
        // Taken down while it was on its way.
        if (posting.tag != SUMMARY_TAG && board.isUnwanted(posting.tag)) cancel(posting.tag)
    }

    fun cancel(tag: String) {
        cancelled.add(tag)
        view.removeAll { it.tag == tag }
        quietly(Unit) { port.cancel(tag) }
        if (board.isTouched(tag)) crossed.add(tag)
    }

    /** True when written, and for an alert of which nothing is written. */
    fun write(
        tag: String,
        seen: Boolean,
    ): Boolean {
        val key = markedKey(tag) ?: return true
        return quietly(false) { marks.set(key, seen) }
    }

    /** Told after the step. */
    fun finish(
        dones: List<(AlertEnd) -> Unit>,
        end: AlertEnd,
    ) {
        dones.forEach { finished.add(end to it) }
    }

    fun takeFinished(): List<Pair<AlertEnd, (AlertEnd) -> Unit>> = finished.toList().also { finished.clear() }
}
