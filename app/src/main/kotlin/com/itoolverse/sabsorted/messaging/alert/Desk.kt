// The worker's own state and its hands on the phone. Only the worker comes here, so it needs no lock.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.AlertChannel

/** Time since boot, and the wait between two looks at what Android lists. */
interface AlertClock {
    fun now(): Long

    fun pause(ms: Long)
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

internal val Kind.isMessage get() = this == Kind.ORDINARY || this == Kind.CODE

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
    var rank: Rank,
    var at: Long,
) {
    val dones = mutableListOf<(AlertEnd) -> Unit>()
    var posts = 1

    /** The list must show this stamp or a later one. Zero: being listed at all is enough. */
    var wantStamp = 0L

    /** The places were all taken when it was posted, so Android did not take it. */
    var isDropped = false

    /** It was to make a noise, and has been handed to Android to make it. */
    var hasSounded = false
    var wantsSound = false

    /** It has had one alert give way. */
    var hasGiven = false

    /** An ordinary alert with this tag is showing, and only the new one counts. */
    var isUpgrade = false

    /** A new look of an alert already dealt with: nothing is noted or counted for it. */
    var isUpdate = false

    val tag get() = posting.tag
}

@Suppress("TooManyFunctions") // The one place that touches the phone.
internal class Desk(
    private val port: ShownAlerts,
    private val marks: SeenMarks,
    val board: Board,
    val clock: AlertClock,
    val limit: Int,
) {
    val pending = LinkedHashMap<String, Item>()

    /** Given up and perhaps still on its way: it holds a place until then. */
    val late = mutableMapOf<String, Item>()

    /** Headers posted and not yet listed: tag to group. */
    val headers = mutableMapOf<String, String>()

    /** When each alert of this process was received. */
    val received = mutableMapOf<String, Long>()

    /** What the person swiped away in this process. */
    val dismissed = mutableSetOf<String>()

    /** Cancelled and perhaps still listed for a moment. */
    private val cancelled = mutableSetOf<String>()

    /** The list as looked at once for this step, less what was cancelled since. */
    val view = mutableListOf<Shown>()
    var isViewed = false
        private set
    var isSummaryAllowed = false

    private val finished = mutableListOf<() -> Unit>()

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

    /**
     * Places taken apart from the summary's and that of [except]: listed, or posted and not yet listed. A header
     * counts only once listed: it may have been dropped, and the summary's place covers one on its way.
     */
    fun places(except: String? = null): Int {
        val there = view.mapNotNullTo(mutableSetOf()) { it.tag }
        val coming = pending.values.filter { !it.isUpdate }.map { it.tag } + late.keys
        return view.count { it.tag != SUMMARY_TAG && (except == null || it.tag != except) } +
            coming.count { it !in there && it != except }
    }

    fun allowed(posting: Posting): Boolean = quietly(false) { port.allowed(posting) }

    fun post(posting: Posting) {
        cancelled.remove(posting.tag)
        quietly(Unit) { port.post(posting) }
        // Taken down by a caller while it was on its way.
        if (posting.tag != SUMMARY_TAG && board.isRemoved(posting.tag)) cancel(posting.tag)
    }

    fun cancel(tag: String) {
        cancelled.add(tag)
        late.remove(tag)
        headers.remove(tag)
        view.removeAll { it.tag == tag }
        quietly(Unit) { port.cancel(tag) }
    }

    /** True when written, and for an alert of which nothing is written. */
    fun mark(
        tag: String,
        seen: Boolean,
    ): Boolean {
        val key = markedKey(tag) ?: return true
        return quietly(false) { marks.set(key, seen) }
    }

    /** Told after the step, outside every lock. */
    fun finish(
        dones: List<(AlertEnd) -> Unit>,
        end: AlertEnd,
    ) {
        dones.forEach { done -> finished.add { done(end) } }
    }

    fun takeFinished(): List<() -> Unit> = finished.toList().also { finished.clear() }
}
