// How long a picture message is waited for. Android's MMS service waits up to 30 minutes of time awake for a
// network, runs four requests of one SIM at once, and holds those of the other SIM until they are done. A wait
// that ended before Android's would call "may not have gone" what is still to go, and another try would send it
// twice. So the wait counts the time the phone is awake, up to a longest time of any kind.
//
// The time awake at the hand-over, in seconds, is kept in `sent_error` of the part while it has no answer.

package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow

/** Longer than Android's own, in time awake. */
internal const val PICTURE_WAIT_MS = 35 * 60_000L

/** The end of the wait however long the phone slept. */
private const val LONGEST_MS = 6 * 60 * 60_000L

/** The least that the job is set for again, once it has come and the phone was not awake for long enough. */
private const val AGAIN_AWAKE_MS = 15 * 60_000L

private const val AT_ONCE = 4
private const val MILLIS_IN_SECOND = 1_000L

internal fun awakeSeconds(uptimeMs: Long) = (uptimeMs / MILLIS_IN_SECOND).toInt()

/** One request in Android's queue for picture messages, a send or a download. */
internal class Queued(
    /** Null for a download, which nothing here waits for. */
    val sendId: Long?,
    val subId: Int?,
    val askedElapsed: Long,
    /** The time awake at the hand-over; null for a download, where it is not kept. */
    val handedUptime: Long?,
    val isAnswered: Boolean = false,
    /** The time awake at which the answer came, where this process saw it. */
    val answeredUptime: Long? = null,
)

/**
 * The time awake at which the wait for each send of [queue] ends. One that waits behind others is waited for
 * from when they are surely done. An answered one holds up nothing from then on, and not at all where when it
 * was answered is not known. A download ahead counts as if it had been asked just before.
 */
internal fun pictureWaitEnds(queue: List<Queued>): Map<Long, Long> {
    val ordered = queue.sortedBy { it.askedElapsed }
    val ends = HashMap<Long, Long>()
    ordered.forEachIndexed { index, one ->
        val handed = one.handedUptime
        if (one.sendId == null || handed == null || one.isAnswered) return@forEachIndexed
        val before =
            ordered.subList(0, index).map {
                val end =
                    when {
                        it.sendId == null -> handed + PICTURE_WAIT_MS
                        it.isAnswered -> it.answeredUptime ?: 0
                        else -> ends.getValue(it.sendId)
                    }
                it.subId to end
            }
        val (same, other) = before.partition { it.first == one.subId }
        val ahead = same.map { it.second }.sortedDescending().getOrNull(AT_ONCE - 1) ?: 0
        val otherSim = other.maxOfOrNull { it.second } ?: 0
        ends[one.sendId] = maxOf(handed, ahead, otherSim) + PICTURE_WAIT_MS
    }
    return ends
}

/** [left] of the wait, 0 when it is over, and the [delay] after which to look again. */
internal class PictureWait(
    val left: Long,
    val delay: Long,
)

/**
 * The wait for [send], handed over [passed] milliseconds ago within the start [bootCount] of the phone.
 * [uptimeMs] is the time awake now, [answered] the time awake at each answer this process saw.
 */
internal suspend fun SendDao.pictureWait(
    send: SendRow,
    passed: Long,
    bootCount: Int,
    uptimeMs: Long,
    answered: Map<Long, Long>,
): PictureWait {
    val parts = picturePartsOf(bootCount).associateBy { it.sendId }
    val sends =
        picturesHandedIn(bootCount).mapNotNull {
            val part = parts[it.id] ?: return@mapNotNull null
            val asked = it.handedElapsed ?: 0
            // Where the time awake is not kept, the time since the start is no less: the wait is only longer.
            val handed = part.sentError?.times(MILLIS_IN_SECOND) ?: asked
            val isAnswered = part.sentResult != null
            Queued(it.id, it.simSubId, asked, handed, isAnswered, answered[it.id])
        }
    val downloads = downloadsAskedIn(bootCount).map { Queued(null, it.simSubId, it.askedElapsed ?: 0, null) }
    val own = sends.firstOrNull { it.sendId == send.id }?.handedUptime
    val end = pictureWaitEnds(sends + downloads)[send.id]
    // Answered, or with nothing handed over: there is nothing to wait for.
    if (own == null || end == null || passed >= LONGEST_MS) return PictureWait(0, 0)
    val left = (end - uptimeMs).coerceAtLeast(0)
    val isOverdue = passed >= end - own
    val delay = if (isOverdue) maxOf(left, AGAIN_AWAKE_MS) else left
    val cap = LONGEST_MS - passed
    return PictureWait(minOf(left, cap), minOf(delay, cap))
}
