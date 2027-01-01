package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState

internal enum class Handed {
    /** Android was called, also when the call threw. */
    YES,

    /** No role or no such SIM, found before anything was written. The send is as it was. */
    UNABLE,

    /** Saved as sending, but not handed over, and saved as such. */
    NO,

    /** The commit failed: nothing more is to be handed over. */
    NOT_SAVED,
}

/** From the check of role and SIM to the call of Android, for one send that has its row. */
@Suppress("LongParameterList") // Each is one thing from outside.
internal class HandOver(
    private val records: SendRecords,
    private val store: SendStore,
    private val port: SmsPort,
    private val access: SmsAccess,
    private val results: ResultRecorder,
    private val choices: suspend () -> SendChoices,
    private val clock: () -> Long,
) {
    private class Ready(
        val row: Long,
        val sim: Sim,
        val parts: List<String>,
        val attempt: Int,
    )

    fun isAble(subId: Int?) = access.isReady() && port.sims()?.any { it.subId == subId } == true

    /** Only where the SIMs are known and the role is there: else nothing is said about the SIM. */
    fun isSimGone(subId: Int?) = subId != null && access.isReady() && port.sims()?.none { it.subId == subId } == true

    /** [send] is in UNDO_WAIT, or in FAILED or UNKNOWN for another try. */
    suspend fun hand(
        send: SendRow,
        subId: Int?,
    ): Handed {
        val ready = ready(send, subId)
        return when {
            ready == null -> Handed.UNABLE
            !commit(send, ready.sim, ready.attempt, ready.parts.size) -> Handed.NOT_SAVED
            else -> call(send, ready)
        }
    }

    private suspend fun ready(
        send: SendRow,
        subId: Int?,
    ): Ready? {
        val row = send.providerId
        val sim = port.sims()?.firstOrNull { it.subId == subId }?.takeIf { access.isReady() }
        val parts = sim?.let { orNull { port.parts(send.body.orEmpty(), it.subId) } }
        if (row == null || sim == null || parts == null) return null
        val attempt = if (send.state == SendState.UNDO_WAIT) send.attempt else send.attempt + 1
        return Ready(row, sim, parts, attempt)
    }

    /** After the commit. */
    private suspend fun call(
        send: SendRow,
        ready: Ready,
    ): Handed {
        // What an earlier try left in doubt stays in doubt.
        val notGone = if (send.state == SendState.UNKNOWN) SendState.UNKNOWN else SendState.FAILED
        val reports = orNull { choices().deliveryReports } == true
        // Before Android is called, so that a death in between leaves a job to end the wait.
        results.handingOver()
        if (!store.setBox(smsRef(ready.row), send.sms(), MessageBox.OUTBOX, ready.sim.subId)) {
            records.change { dao ->
                dao.move(send.id, SendState.SENDING, notGone)
                // Never handed over, so these must not count as unanswered later.
                dao.deleteParts(send.id, ready.attempt)
                dao.follow(send.operationId)
            }
            results.notHandedOver()
            return Handed.NO
        }
        val sent = ready.parts.indices.map { ResultAddress(send.id, ready.attempt, it, isDelivery = false) }
        val delivered = sent.map { it.copy(isDelivery = true) }.takeIf { reports }
        if (orNull { port.send(send.recipient, ready.parts, ready.sim.subId, sent, delivered) } == null) {
            records.move(send.id, SendState.SENDING, SendState.UNKNOWN)
            store.setBox(smsRef(ready.row), send.sms(), MessageBox.FAILED)
        }
        results.handedOver(send.id)
        return Handed.YES
    }

    private suspend fun commit(
        send: SendRow,
        sim: Sim,
        attempt: Int,
        partCount: Int,
    ): Boolean =
        records.change { dao ->
            if (results.holdsSuccess(send.id)) return@change null
            // A success that was stored and not yet worked into the state: it went.
            val stored = stateOf(dao.parts(send.id).attempts(), isWaitOver = true)
            if (stored == SendState.SENT || stored == SendState.DELIVERED) return@change null
            val changed =
                dao.toSending(
                    id = send.id,
                    from = send.state,
                    attempt = attempt,
                    partCount = partCount,
                    handedAt = clock(),
                    handedElapsed = port.elapsedMs(),
                    bootCount = port.bootCount(),
                    simSlot = sim.slot,
                    simSubId = sim.subId,
                    // Kept for picture messages alone.
                    handedUptime = null,
                )
            if (changed != 1) return@change null
            dao.insertParts(List(partCount) { SendPartRow(send.id, attempt, it) })
            true
        } == true
}
