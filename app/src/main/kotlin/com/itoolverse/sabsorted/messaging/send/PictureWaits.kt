// How long a picture message is waited for. Android's MMS service waits up to 30 minutes for a network, runs four
// requests of one SIM at once, and holds those of the other SIM until they are done. A wait that ended before
// Android's would call "may not have gone" what is still to go, and another try would send it twice.

package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendRow

/** Longer than Android's own, in running time. */
internal const val PICTURE_WAIT_MS = 35 * 60_000L

private const val AT_ONCE = 4

/**
 * The running time at which the wait for each of [handed] ends, by send. [handed] are the picture messages handed
 * over since the phone started, in that order. One that waits behind others is waited for from when they are
 * surely done. When an answered one stopped waiting is not kept, so it counts as if it had taken its whole time:
 * the wait is then longer than it needed to be, never shorter.
 */
internal fun pictureWaitEnds(handed: List<SendRow>): Map<Long, Long> {
    val ends = HashMap<Long, Long>()
    handed.forEachIndexed { index, send ->
        val before = handed.subList(0, index)
        val (same, other) = before.partition { it.simSubId == send.simSubId }
        val ahead = same.getOrNull(same.size - AT_ONCE)?.let { ends.getValue(it.id) } ?: 0
        val otherSim = other.maxOfOrNull { ends.getValue(it.id) } ?: 0
        ends[send.id] = maxOf(send.handedElapsed ?: 0, ahead, otherSim) + PICTURE_WAIT_MS
    }
    return ends
}
