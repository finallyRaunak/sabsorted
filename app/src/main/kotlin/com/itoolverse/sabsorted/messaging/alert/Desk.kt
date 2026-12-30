// What the parts of the poster share. Everything here is used with the poster's lock held.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.AlertChannel

/** Time since boot, and the wait between two looks at what Android lists. */
interface AlertClock {
    fun now(): Long

    fun pause(ms: Long)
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

/** A message alert, a last copy or a problem handed to Android and not yet seen in its list. */
internal class Item(
    var posting: Posting,
    val kind: Kind,
    var rank: Rank,
    var at: Long,
) {
    val dones = mutableListOf<(AlertEnd) -> Unit>()
    var tries = 0

    /** A place under the limit is counted for it, listed or not. */
    var holdsPlace = false

    /** An ordinary alert with this tag is showing, and only the new one counts. */
    var isUpgrade = false

    val tag get() = posting.tag
}

internal class SentHeader(
    val group: String,
    val at: Long,
)

internal class Desk(
    private val port: ShownAlerts,
    private val marks: SeenMarks,
    val clock: AlertClock,
    val limit: Int,
) {
    val pending = LinkedHashMap<String, Item>()

    /** Headers posted and not yet listed, by tag. */
    val headers = mutableMapOf<String, SentHeader>()

    /** When each alert of this process was received. */
    val received = mutableMapOf<String, Long>()

    /** Cancelled and perhaps still listed for a moment. */
    private val cancelled = mutableSetOf<String>()

    private val finished = mutableListOf<() -> Unit>()
    private var lastStamp = 0L

    fun stamp(): Long = maxOf(clock.now(), lastStamp + 1).also { lastStamp = it }

    /** Null when Android cannot be asked. */
    fun view(): List<Shown>? {
        val listed = runCatching { port.list() }.getOrNull() ?: return null
        cancelled.retainAll(listed.mapNotNull { it.tag }.toSet())
        return listed.filter { it.tag !in cancelled }
    }

    fun rank(shown: Shown) = Rank(received[shown.tag], shown.listDateMs, shown.postedAt)

    fun allowed(posting: Posting): Boolean = runCatching { port.allowed(posting) }.getOrDefault(false)

    /** False when the port threw: nothing was handed to Android. */
    fun post(posting: Posting): Boolean {
        cancelled.remove(posting.tag)
        return runCatching { port.post(posting) }.isSuccess
    }

    fun cancel(tag: String) {
        cancelled.add(tag)
        headers.remove(tag)
        received.remove(tag)
        runCatching { port.cancel(tag) }
    }

    /** True when written, and for an alert of which nothing is written. */
    fun mark(
        tag: String,
        seen: Boolean,
    ): Boolean {
        val key = markedKey(tag) ?: return true
        return runCatching { marks.set(key, seen) }.getOrDefault(false)
    }

    /** Told once the lock is given up. */
    fun finish(
        dones: List<(AlertEnd) -> Unit>,
        end: AlertEnd,
    ) {
        dones.forEach { done -> finished.add { done(end) } }
    }

    fun takeFinished(): List<() -> Unit> = finished.toList().also { finished.clear() }
}
