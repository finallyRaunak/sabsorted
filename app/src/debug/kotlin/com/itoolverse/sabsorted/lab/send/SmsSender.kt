// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep

const val BOX_SENT = 2
const val BOX_OUTBOX = 4
const val BOX_FAILED = 5

/** What the send steps ask of Android. */
@Suppress("TooManyFunctions")
interface SendPlatform {
    fun isAllowed(): Boolean

    fun isRoleHeld(): Boolean

    fun activeSims(): List<Int>

    fun defaultSim(): Int

    fun elapsedMillis(): Long

    fun wallMillis(): Long

    fun bootCount(): Int

    fun insertFailedRow(record: SendRecord): Long

    fun findRow(
        record: SendRecord,
        claimed: Set<Long>,
    ): Long

    fun setBox(
        record: SendRecord,
        box: Int,
    ): Int

    fun deleteRow(record: SendRecord): Int

    fun divide(
        text: String,
        subId: Int,
    ): List<String>

    fun send(
        record: SendRecord,
        parts: List<String>,
    )
}

/** The only numbers the lab sends to. Never a valid one. */
internal val MADE_UP_NUMBER = Regex("""\+915550\d{6}""")

private const val NO_SIM_CHOSEN = -1
private const val TEN_MINUTES = 600_000L
private const val LATE_LIMIT = 30_000L

// How a part's result is written as one number: attempt, part, then a code below 1000.
private const val ATTEMPT_UNIT = 1_000_000L
private const val PART_UNIT = 1_000L
private const val UNREADABLE = 999
private const val CODE_ZERO = 998
private const val OTHER_NETWORK = 900

private val HANDED = setOf(SendState.SENDING)

/** The box of a send's row in Android's store. */
private fun boxOf(state: SendState) =
    when (state) {
        SendState.SENDING -> BOX_OUTBOX
        SendState.SENT, SendState.DELIVERED -> BOX_SENT
        else -> BOX_FAILED
    }

/** What became of the text of a reply from an alert or the call screen. */
enum class ReplyEnd { HANDED_ON, KEPT, LOST }

private class Staged(
    val id: Long? = null,
    /** The text is in a send or in the draft. */
    val saved: Boolean = false,
)

/**
 * The send steps of DATA-21. Each change of state names the state it expects, so of two callers
 * only the first goes on. [process] marks the sends this process owns.
 */
@Suppress("TooManyFunctions")
class SmsSender(
    private val store: SendStore,
    private val log: LabLog,
    private val platform: SendPlatform,
    private val process: Long,
    private val afterHandOver: () -> Unit = {},
) {
    /**
     * Steps 1 and 2 for a text that did not come from the box, such as a reply from the call
     * screen: the draft is left as it is. Returns null when it cannot go.
     */
    fun prepare(
        number: String,
        text: String,
        subId: Int = NO_SIM_CHOSEN,
        undoMillis: Long = 0,
    ): Long? = if (allowed(number)) stage(number, subId, undoMillis) { text }.id else null

    /**
     * Steps 1 and 2 for a send from the box: the draft becomes the send in one write. With no
     * draft there is no send, so a second tap does nothing. Returns null, with the text still in
     * the draft, when it cannot go.
     */
    fun prepareFromBox(
        number: String,
        undoMillis: Long = 0,
    ): Long? {
        if (!allowed(number)) return null
        return stage(number, NO_SIM_CHOSEN, undoMillis) {
            drafts[number]?.takeIf { it.isNotBlank() }?.also { drafts.remove(number) }
        }.id
    }

    /** A reply from an alert or the call screen: no undo time, and its text is never lost silently. */
    fun reply(
        number: String,
        text: String,
        subId: Int = NO_SIM_CHOSEN,
    ): ReplyEnd {
        val staged = if (allowed(number)) stage(number, subId, 0) { text } else Staged()
        val id = staged.id
        return when {
            id != null -> if (handOver(id)) ReplyEnd.HANDED_ON else ReplyEnd.KEPT
            staged.saved -> ReplyEnd.KEPT
            else -> keep(number, text, subId)
        }
    }

    /**
     * Steps 4 to 6. True when Android took the message. [checkSim] is off only to learn what
     * Android itself answers without the SIM.
     */
    @Suppress("ReturnCount")
    fun handOver(
        id: Long,
        checkSim: Boolean = true,
    ): Boolean {
        val waiting = store.read().send(id)?.takeIf { it.state == SendState.UNDO_WAIT } ?: return false
        val blocked = blocker(waiting, checkSim)
        if (blocked != null) {
            fail(id, blocked)
            return false
        }
        val parts = platform.divide(waiting.text, waiting.subId)
        val committing = runCatching { commit(id, parts.size) }
        if (committing.isFailure) {
            // Nothing was handed over: the text goes back, and if that cannot be saved either, it waits.
            error(id, Reason.STORE)
            runCatching { undo(id) }
            return false
        }
        val record = committing.getOrNull() ?: return false
        committed(id, SendState.SENDING)
        if (platform.setBox(record, BOX_OUTBOX) != 1) {
            move(id, HANDED, SendState.FAILED, Reason.BOX)
            return false
        }
        log.add(LabArea.SEND, LabStep.HANDED_OVER, id, 0)
        val taken = runCatching { platform.send(record, parts) }.isSuccess
        if (taken) {
            log.add(LabArea.SEND, LabStep.HANDED_OVER, id, 1)
            afterHandOver()
        } else {
            // It may or may not have gone.
            move(id, HANDED, SendState.UNKNOWN, Reason.SEND_THREW)
        }
        return taken
    }

    /** The undo time is over. A timer held up for too long sends nothing. */
    fun timeUp(id: Long) {
        val record = store.read().send(id) ?: return
        val late = platform.elapsedMillis() - record.undoUntil
        log.add(LabArea.SEND, LabStep.UNDO_FIRED, id, late)
        if (late > LATE_LIMIT) fail(id, Reason.LATE) else handOver(id)
    }

    /** Takes back a send that has not been handed over: its text becomes the draft again. */
    fun undo(id: Long): Boolean {
        var length = 0
        val record =
            store.edit {
                send(id)?.takeIf { it.state == SendState.UNDO_WAIT && it.owner == process }?.also {
                    it.state = SendState.DRAFT
                    val draft = merged(it.text, drafts[it.number])
                    drafts[it.number] = draft
                    length = draft.length
                }
            } ?: return false
        committed(id, SendState.DRAFT)
        log.add(LabArea.SEND, LabStep.DRAFT_SAVED, id, length.toLong())
        drop(record)
        return true
    }

    fun result(
        address: ResultAddress,
        code: Int,
    ) {
        // 0 stands for an accepted part, so Android's own result 0 is written apart.
        val written =
            when (code) {
                RESULT_ACCEPTED -> 0
                0 -> CODE_ZERO
                else -> code
            }
        log.add(LabArea.SEND, LabStep.SENT_RESULT, address.send, encoded(address, written))
        record(address) { if (it.result == RESULT_ACCEPTED) it else it.copy(result = code) }
    }

    /** [status] is `SmsMessage.getStatus()`, negative when the report could not be read. */
    fun delivery(
        address: ResultAddress,
        status: Int,
    ) {
        val written =
            when {
                status < 0 -> UNREADABLE
                status >= OTHER_NETWORK -> OTHER_NETWORK + deliveryOf(status).ordinal
                else -> status
            }
        log.add(LabArea.SEND, LabStep.DELIVERY_RESULT, address.send, encoded(address, written))
        record(address) { it.copy(delivery = it.delivery.then(deliveryOf(status))) }
    }

    /** What is done at a start: "next start" in the table of DATA-21. */
    fun recover(limitMillis: Long = TEN_MINUTES) {
        store.read().sends.forEach {
            val ours = it.owner == process
            when {
                it.state == SendState.SENDING -> timeOut(it, limitMillis)
                ours -> Unit
                it.state == SendState.DRAFT -> drop(it)
                it.state == SendState.UNDO_WAIT -> abandon(it)
                else -> settle(it)
            }
        }
    }

    private fun timeOut(
        record: SendRecord,
        limitMillis: Long,
    ) {
        val reason =
            when {
                record.boot != platform.bootCount() -> Reason.REBOOT
                platform.elapsedMillis() - record.handedAt > limitMillis -> Reason.TIMEOUT
                else -> return
            }
        move(record.id, HANDED, SendState.UNKNOWN, reason)
    }

    /** The app died in the undo time: nothing was sent, and it is never sent by itself. */
    private fun abandon(record: SendRecord) {
        // Claimed first, so that a second recovery in this process leaves it alone.
        val claimed =
            store.edit {
                send(record.id)?.takeIf { it.state == SendState.UNDO_WAIT && it.owner != process }?.also {
                    it.owner = process
                }
            }
        if (claimed == null) return
        if (record.rowId == 0L) {
            val taken = store.read().sends.mapTo(mutableSetOf()) { it.rowId }
            val found = platform.findRow(record, taken)
            if (found == 0L) writeRow(record, giveBack = false) else saveRow(record, found)
        }
        move(record.id, setOf(SendState.UNDO_WAIT), SendState.FAILED, Reason.DIED)
    }

    private fun allowed(number: String): Boolean {
        val refused =
            when {
                !platform.isAllowed() -> Reason.NOT_ALLOWED
                !MADE_UP_NUMBER.matches(number) -> Reason.NUMBER
                else -> null
            }
        if (refused != null) error(0, refused)
        return refused == null
    }

    /** Saves the send with the text [source] gives, in one write, then writes its row. */
    private fun stage(
        number: String,
        subId: Int,
        undoMillis: Long,
        source: SendData.() -> String?,
    ): Staged {
        val sim = chooseSim(subId)
        val saving =
            runCatching {
                store.edit {
                    source()?.let { text ->
                        SendRecord(newId(platform.wallMillis()), number, text, sim).also {
                            it.dateMillis = platform.wallMillis()
                            it.owner = process
                            it.undoUntil = platform.elapsedMillis() + undoMillis
                            it.wantDelivery = wantDelivery
                            sends += it
                        }
                    }
                }
            }
        if (saving.isFailure) error(0, Reason.STORE)
        val record = saving.getOrNull() ?: return Staged()
        committed(record.id, SendState.UNDO_WAIT)
        return Staged(id = record.id.takeIf { writeRow(record) }, saved = true)
    }

    /** The send could not be saved: the draft, else a row of Android's store, keeps the text. */
    private fun keep(
        number: String,
        text: String,
        subId: Int,
    ): ReplyEnd {
        val drafted = runCatching { store.edit { drafts[number] = merged(text, drafts[number]) } }.isSuccess
        val kept =
            drafted ||
                platform.insertFailedRow(
                    SendRecord(0, number, text, subId).also { it.dateMillis = platform.wallMillis() },
                ) > 0
        if (!kept) error(0, Reason.LOST)
        return if (kept) ReplyEnd.KEPT else ReplyEnd.LOST
    }

    private fun writeRow(
        record: SendRecord,
        giveBack: Boolean = true,
    ): Boolean {
        val row = platform.insertFailedRow(record)
        if (row > 0) {
            saveRow(record, row)
            return true
        }
        error(record.id, Reason.ROW_REFUSED)
        if (giveBack) {
            // In one write. If it fails the send stays, and keeps the text.
            runCatching {
                store.edit {
                    sends.removeAll { it.id == record.id }
                    drafts[record.number] = merged(record.text, drafts[record.number])
                }
            }
        }
        return false
    }

    private fun saveRow(
        record: SendRecord,
        row: Long,
    ) {
        record.rowId = row
        store.edit { send(record.id)?.rowId = row }
        log.add(LabArea.SEND, LabStep.WRITTEN, record.id, row)
    }

    /** Removes the row of a send that became a draft. A row that stays is tried again at a later start. */
    private fun drop(record: SendRecord) {
        if (record.rowId > 0 && platform.deleteRow(record) != 1) {
            error(record.id, Reason.BOX)
            // Without the role the row cannot go. Once the role is back the next start removes it.
            if (!platform.isRoleHeld()) return
        }
        store.edit { sends.removeAll { it.id == record.id } }
    }

    private fun blocker(
        record: SendRecord,
        checkSim: Boolean,
    ): Reason? {
        val sims = platform.activeSims()
        return when {
            !platform.isAllowed() -> Reason.NOT_ALLOWED
            !platform.isRoleHeld() -> Reason.ROLE
            !checkSim -> null
            sims.isEmpty() -> Reason.NO_SIM
            record.subId !in sims -> Reason.SIM_GONE
            else -> null
        }
    }

    // The app never switches SIM by itself: an asked-for one stays, even when it is gone.
    private fun chooseSim(asked: Int): Int {
        if (asked != NO_SIM_CHOSEN) return asked
        val sims = platform.activeSims()
        return platform.defaultSim().takeIf { it in sims } ?: sims.singleOrNull() ?: NO_SIM_CHOSEN
    }

    /** Step 5 up to the commit: the state and the part rows, in one write. Null if another won. */
    private fun commit(
        id: Long,
        parts: Int,
    ): SendRecord? =
        store.edit {
            send(id)?.takeIf { it.state == SendState.UNDO_WAIT }?.also { record ->
                record.state = SendState.SENDING
                record.handedAt = platform.elapsedMillis()
                record.boot = platform.bootCount()
                record.parts += (1..parts).map { PartResult(record.attempt, it) }
            }
        }

    private fun fail(
        id: Long,
        reason: Reason,
    ) = move(id, setOf(SendState.UNDO_WAIT), SendState.FAILED, reason)

    private fun move(
        id: Long,
        from: Set<SendState>,
        to: SendState,
        reason: Reason,
    ) {
        val record =
            store.edit {
                send(id)?.takeIf { it.state in from }?.also {
                    it.state = to
                    it.reason = reason
                    it.owner = process
                }
            } ?: return
        committed(id, to)
        error(id, reason)
        settle(record)
    }

    /** Steps 7 and 8: records one part's answer, works out the state, then rewrites the row's box. */
    private fun record(
        address: ResultAddress,
        answer: (PartResult) -> PartResult,
    ) {
        var changed = false
        val record =
            store.edit {
                val send = send(address.send) ?: return@edit null
                val index = send.parts.indexOfFirst { it.attempt == address.attempt && it.part == address.part }
                if (index < 0) return@edit null
                send.parts[index] = answer(send.parts[index])
                val worked = stateOf(send.parts, send.attempt)
                // Some parts answering does not put a send that timed out back to waiting.
                val next = if (worked == SendState.SENDING) send.state else worked
                changed = next != send.state
                send.state = next
                if (changed) send.reason = reasonOf(next)
                send
            }
        if (record == null) {
            error(address.send, Reason.UNKNOWN_RESULT)
            return
        }
        if (changed) committed(record.id, record.state)
        settle(record)
    }

    private fun reasonOf(state: SendState) =
        if (state == SendState.FAILED || state == SendState.UNKNOWN) Reason.NETWORK else Reason.NONE

    private fun settle(record: SendRecord) {
        if (record.rowId > 0 && platform.setBox(record, boxOf(record.state)) != 1) error(record.id, Reason.BOX)
    }

    private fun encoded(
        address: ResultAddress,
        code: Int,
    ) = address.attempt * ATTEMPT_UNIT + address.part * PART_UNIT + code

    private fun committed(
        id: Long,
        state: SendState,
    ) = log.add(LabArea.SEND, LabStep.COMMITTED, id, state.ordinal.toLong())

    // A full phone must not stop the path that is saving a text because a log line failed.
    private fun error(
        id: Long,
        reason: Reason,
    ) {
        runCatching { log.add(LabArea.SEND, LabStep.ERROR, id, reason.ordinal.toLong()) }
    }
}
