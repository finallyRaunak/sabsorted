// The second announcement of a message: it saves what the delivery did not, and never doubles what is there.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.hand.Hand

internal const val LOOK_BACK_MS = 10 * 60 * 1_000L

/**
 * A second announcement of any message. [work] gives true when [hand] went with the message to its alert. Without
 * the role the message is not this app's to save; a check that fails is no answer.
 */
internal fun announcement(
    hand: Hand,
    holdsRole: () -> Boolean,
    work: () -> Boolean,
) {
    var isPassedOn = false
    try {
        if (receiving { holdsRole() } != false) isPassedOn = work()
    } finally {
        if (!isPassedOn) receiving { hand.release() }
    }
}

/**
 * Android announces each SMS to the SMS app first and then to every app (DATA-16). This takes the second
 * announcement, on the thread of its broadcast and under the rules of [Receiver]. When in doubt it stores: a
 * double is better than a loss.
 */
class SecondChance(
    private val parts: ReceiveParts,
    private val receiver: Receiver,
    private val holdsRole: () -> Boolean,
) {
    /** [ref] is null for a message held in a file. */
    private class Found(
        val ref: MessageRef?,
        val dateMs: Long = 0,
    )

    fun announced(
        raw: IncomingSms,
        hand: Hand,
    ) = announcement(hand, holdsRole) { keptIfMissing(raw, hand) }

    /** True when the message was missing, and [hand] went with it to its alert. */
    private fun keptIfMissing(
        raw: IncomingSms,
        hand: Hand,
    ): Boolean {
        val deliveries = receiver.memory.deliveries
        val arrived = receiver.read(raw)
        val key = receiving { deliveries.keyOf(raw, arrived.joined?.sms) }
        val isSaved = key != null && receiving { deliveries.take(key) } == true
        val found = if (isSaved) null else find(arrived)
        // This process may have started for this broadcast, after one that ended before its alert.
        if (found != null) {
            keepWhatTheRowLacks(found, arrived)
            receiver.follow(found.ref)
        }
        val isMissing = !isSaved && found == null
        if (isMissing) {
            val replaces = key?.let { receiving { deliveries.lastCopyOf(it) } }.orEmpty()
            receiver.keep(arrived, hand, replaces)
        }
        return isMissing
    }

    // The delivery may have ended after its row and before the parts it could not read were kept.
    private fun keepWhatTheRowLacks(
        found: Found,
        arrived: Arrived,
    ) {
        val ref = found.ref.takeIf { arrived.joined?.isPartMissing == true } ?: return
        if (receiving { parts.heldFiles().isPartMissing(ref, found.dateMs) } != true) {
            receiver.keepMissing(ref, found.dateMs, arrived.raw)
        }
    }

    /** Null when the message is nowhere, or a look-up failed. The files are asked first: they become rows. */
    private fun find(arrived: Arrived): Found? {
        val sms = arrived.joined?.sms
        return when {
            sms == null -> Found(null).takeIf { isHeld { it is HeldMessage.RawSms && it.isOf(arrived.raw) } }

            // With no time from the network, two messages with the same words cannot be told apart.
            (sms.sentAtMs ?: 0) <= 0 -> null

            isHeld { it is HeldMessage.Sms && it.sms.isSameAs(sms) } -> Found(null)

            else -> stored(sms, arrived.atMs)
        }
    }

    // No upper limit: after a clock was set back, the row of this very message is dated later than now.
    private fun stored(
        sms: NewSms,
        arrivedAtMs: Long,
    ): Found? {
        val rows = receiving { parts.receiveStore().findSms(sms, arrivedAtMs - LOOK_BACK_MS) }
        val row = (rows as? StoreAnswer.Rows)?.value?.firstOrNull()
        return row?.let { Found(MessageRef(MessageKind.SMS, it.id), it.dateMs) }
    }

    private fun isHeld(isIt: (HeldMessage) -> Boolean): Boolean =
        receiving { parts.heldFiles().list().any { isIt(it.message) } } == true

    private fun NewSms.isSameAs(other: NewSms) =
        sender == other.sender && body == other.body && sentAtMs == other.sentAtMs && subId == other.subId

    private fun HeldMessage.RawSms.isOf(raw: IncomingSms) =
        subId == raw.subId &&
            pdus.size == raw.pdus.size &&
            pdus.indices.all { pdus[it].contentEquals(raw.pdus[it]) }
}
