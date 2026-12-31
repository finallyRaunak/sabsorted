// From the check of role and SIM to the call of Android, for one picture message that has its row. The same steps
// as for an SMS, with one part and one result for the whole message.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Handed
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import com.itoolverse.sabsorted.messaging.send.ResultRecorder
import com.itoolverse.sabsorted.messaging.send.SendRecords
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SmsPort
import com.itoolverse.sabsorted.messaging.send.attempts
import com.itoolverse.sabsorted.messaging.send.awakeSeconds
import com.itoolverse.sabsorted.messaging.send.follow
import com.itoolverse.sabsorted.messaging.send.stateOf

@Suppress("LongParameterList") // Each is one thing from outside.
internal class PictureHandOver(
    private val records: SendRecords,
    private val store: PictureSendStore,
    private val files: SendFiles,
    private val port: SmsPort,
    private val sendPort: PictureSendPort,
    private val access: SmsAccess,
    private val results: ResultRecorder,
    private val clock: () -> Long,
) {
    private class Ready(
        val row: Long,
        val transactionId: String,
        val file: String,
        val sim: Sim,
        val attempt: Int,
    )

    /** [send] is in UNDO_WAIT, or in FAILED or UNKNOWN for another try. */
    suspend fun hand(
        send: SendRow,
        subId: Int?,
    ): Handed {
        val ready = ready(send, subId)
        return when {
            ready == null -> Handed.UNABLE
            !commit(send, ready) -> Handed.NOT_SAVED
            else -> call(send, ready)
        }
    }

    @Suppress("ReturnCount") // One for each thing that must be there.
    private fun ready(
        send: SendRow,
        subId: Int?,
    ): Ready? {
        val sim = port.sims()?.firstOrNull { it.subId == subId }?.takeIf { access.isReady() } ?: return null
        if (sendPort.isCutOff()) return null
        val row = send.providerId ?: return null
        val transactionId = send.transactionId ?: return null
        val file = send.pduFile?.takeIf { files.size(it) > 0 } ?: return null
        val attempt = if (send.state == SendState.UNDO_WAIT) send.attempt else send.attempt + 1
        return Ready(row, transactionId, file, sim, attempt)
    }

    private suspend fun commit(
        send: SendRow,
        ready: Ready,
    ): Boolean =
        records.change { dao ->
            // A success that was stored and not yet worked into the state: it went.
            val stored = stateOf(dao.parts(send.id).attempts(), isWaitOver = true)
            if (stored == SendState.SENT || stored == SendState.DELIVERED) return@change null
            val changed =
                dao.toSending(
                    id = send.id,
                    from = send.state,
                    attempt = ready.attempt,
                    partCount = 1,
                    handedAt = clock(),
                    handedElapsed = port.elapsedMs(),
                    bootCount = port.bootCount(),
                    simSlot = ready.sim.slot,
                    simSubId = ready.sim.subId,
                )
            if (changed != 1) return@change null
            val awake = awakeSeconds(port.uptimeMs())
            dao.insertParts(listOf(SendPartRow(send.id, ready.attempt, 0, sentError = awake)))
            true
        } == true

    /** After the commit. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote the message.
    private suspend fun call(
        send: SendRow,
        ready: Ready,
    ): Handed {
        // What an earlier try left in doubt stays in doubt.
        val notGone = if (send.state == SendState.UNKNOWN) SendState.UNKNOWN else SendState.FAILED
        // Before Android is called, so that a death in between leaves a job to end the wait.
        results.handingOver()
        if (!store.setBox(ready.row, ready.transactionId, MessageBox.OUTBOX, ready.sim.subId)) {
            records.change { dao ->
                dao.move(send.id, SendState.SENDING, notGone)
                dao.deleteParts(send.id, ready.attempt)
                dao.follow(send.operationId)
            }
            results.notHandedOver()
            return Handed.NO
        }
        try {
            val address = ResultAddress(send.id, ready.attempt, 0, isDelivery = false)
            sendPort.send(ready.file, ready.sim.subId, address)
        } catch (e: Exception) {
            records.move(send.id, SendState.SENDING, SendState.UNKNOWN)
            store.setBox(ready.row, ready.transactionId, MessageBox.FAILED)
        }
        results.handedOver(send.id)
        return Handed.YES
    }
}
