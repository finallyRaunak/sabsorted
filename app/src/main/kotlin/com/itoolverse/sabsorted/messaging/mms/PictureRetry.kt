// Another try of a picture message, on the person's tap alone.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Handed
import com.itoolverse.sabsorted.messaging.send.SendRecords

/** "Try again" for a picture message. Call under the send lock. */
internal class PictureRetry(
    private val parts: PictureSendParts,
    private val records: SendRecords,
    private val rows: PictureRows,
    private val handOver: PictureHandOver,
) {
    /**
     * [waiting] are the sends whose undo time this process is counting. [limitKb] is the person's own size limit as
     * it is now.
     */
    @Suppress("LongParameterList") // What the tap says, and what stands now.
    suspend fun run(
        sendId: Long,
        subId: Int?,
        seenAttempt: Int,
        waiting: Set<Long>,
        limitKb: Int?,
    ): PictureStart {
        val isUpToDate = parts.results.bringUpToDate(sendId)
        val send = triable(sendId, waiting)?.takeIf { isUpToDate && it.attempt == seenAttempt }
        val refusal = send?.let { refusalFor(it, subId ?: it.simSubId, limitKb) }
        return when {
            send == null -> PictureStart.NotSent(sendId)
            refusal != null -> PictureStart.Refused(refusal)
            !rows.ensure(send) -> PictureStart.NotSent(sendId)
            else -> handAgain(sendId, subId ?: send.simSubId)
        }
    }

    private suspend fun handAgain(
        sendId: Long,
        subId: Int?,
    ): PictureStart {
        val handed = records.send(sendId)?.let { handOver.hand(it, subId) }
        return if (handed == Handed.YES) PictureStart.HandedOver(sendId) else PictureStart.NotSent(sendId)
    }

    private suspend fun triable(
        sendId: Long,
        waiting: Set<Long>,
    ): SendRow? {
        val send = records.send(sendId)?.takeIf { it.kind == MessageKind.MMS } ?: return null
        // Left waiting by a commit that failed.
        if (send.state == SendState.UNDO_WAIT && sendId !in waiting) {
            records.move(sendId, SendState.UNDO_WAIT, SendState.FAILED)
        }
        return records.send(sendId)?.takeIf { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
    }

    // The message was made for the limits of another SIM, maybe.
    @Suppress("ReturnCount") // No SIMs known, or not the chosen one.
    private fun refusalFor(
        send: SendRow,
        subId: Int?,
        limitKb: Int?,
    ): PictureRefusal? {
        val sims = parts.port.sims() ?: return PictureRefusal.SimUnknown
        val sim = sims.firstOrNull { it.subId == subId } ?: return PictureRefusal.SimGone
        val limits = parts.limits.of(sim.subId)
        val size = send.pduFile?.let(parts.files::size) ?: 0
        val people = send.recipient.split('\n').size
        val maxBytes = limits.withLimit(limitKb)
        return when {
            size <= 0 -> PictureRefusal.Unreadable
            parts.sendPort.isCutOff() -> PictureRefusal.FlightMode
            !limits.isEnabled -> PictureRefusal.NoPictureMessages
            !limits.isGroupAllowed && '\n' in send.recipient -> PictureRefusal.NoGroupMessages
            people > limits.maxRecipients -> PictureRefusal.TooManyPeople(limits.maxRecipients)
            size > maxBytes -> PictureRefusal.TooLarge(maxBytes)
            else -> null
        }
    }
}
