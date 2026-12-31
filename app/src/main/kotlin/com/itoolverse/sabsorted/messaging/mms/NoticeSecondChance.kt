// The second announcement of a picture notice: it saves what the delivery did not, and never doubles.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import com.itoolverse.sabsorted.messaging.receive.LOOK_BACK_MS
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.announcement
import com.itoolverse.sabsorted.messaging.receive.receiving

/**
 * Android announces each notice to the SMS app first and then to every app. This takes the second announcement,
 * on the thread of its broadcast and under the rules of [Receiver]. It follows every notice, so one that this
 * process saved is left at once. When in doubt it saves: a double is better than a loss.
 */
class NoticeSecondChance(
    private val receiver: Receiver,
    private val notices: () -> Notices,
    private val holdsRole: () -> Boolean,
) {
    fun announced(
        bytes: ByteArray,
        subId: Int?,
        hand: Hand,
    ) = announcement(hand, holdsRole) { keptIfMissing(bytes, subId, hand) }

    /** True when the notice was missing, and [hand] went with it to its alert. */
    private fun keptIfMissing(
        bytes: ByteArray,
        subId: Int?,
        hand: Hand,
    ): Boolean {
        val deliveries = receiver.memory.deliveries
        val key = receiving { receiver.noticeKey(bytes, subId) }
        val isSaved = key != null && receiving { deliveries.take(key) } == true
        // A report or another push is left to the delivery.
        val isLeft = isSaved || receiving { readMms(bytes) } == MmsRead.Other
        val found = if (isLeft) null else find(bytes, subId)
        // This process may have started for this broadcast, after one that ended before its alert.
        if (found != null) receiver.follow(found.ref)
        val isMissing = !isLeft && found == null
        if (isMissing) {
            val replaces = key?.let { receiving { deliveries.lastCopyOf(it) } }.orEmpty()
            receiver.keepNotice(notices, bytes, subId, hand, replaces)
        }
        return isMissing
    }

    private fun find(
        bytes: ByteArray,
        subId: Int?,
    ): AnnouncedNotice? {
        val nowMs = receiving { receiver.memory.arrivals.next() } ?: System.currentTimeMillis()
        return receiving { notices().findAnnounced(bytes, subId, nowMs - LOOK_BACK_MS, nowMs) }
    }
}
