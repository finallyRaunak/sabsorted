package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.OutboxRow
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StoreDraft

private val SENT_SIDE = setOf(MessageBox.SENT, MessageBox.OUTBOX, MessageBox.FAILED, MessageBox.QUEUED)

class FakeRow(
    val address: String,
    val body: String,
    val dateMs: Long,
    var subId: Int?,
    var box: MessageBox,
    val threadId: Long? = null,
) {
    fun isMessage(sms: OutgoingSms) = address == sms.address && body == sms.body && dateMs == sms.dateMs
}

enum class StoreCall { INSERT, FIND, SET_BOX, DELETE, OUTBOX, DRAFTS, DELETE_DRAFT }

/**
 * Android's store as [SendStore] shows it. [beforeCall] may take access away, change the rows or throw, so that
 * anything can happen between two calls. A call in [refused] does nothing and says so.
 */
class FakeSendStore : SendStore {
    val rows = sortedMapOf<Long, FakeRow>()
    val calls = mutableListOf<StoreCall>()
    val refused = mutableSetOf<StoreCall>()
    var hasAccess = true
    var beforeCall: (StoreCall) -> Unit = {}

    /** The next insert writes its row and answers 0. */
    var losesInsertAnswer = false

    fun put(
        sms: OutgoingSms,
        box: MessageBox,
    ): Long {
        // As SQLite numbers a table without AUTOINCREMENT: the id of the last row is used again.
        val id = (rows.keys.maxOrNull() ?: 0) + 1
        rows[id] = FakeRow(sms.address, sms.body, sms.dateMs, sms.subId, box)
        return id
    }

    override fun insertFailed(sms: OutgoingSms): Long {
        if (!allows(StoreCall.INSERT)) return 0
        val id = put(sms, MessageBox.FAILED)
        return id.takeUnless { losesInsertAnswer }.also { losesInsertAnswer = false } ?: 0
    }

    override fun find(sms: OutgoingSms): StoreAnswer<List<Long>> =
        answer(StoreCall.FIND) {
            rows.filterValues { it.isMessage(sms) && it.subId == sms.subId && it.box in SENT_SIDE }.keys.toList()
        }

    override fun findOnAnySim(sms: OutgoingSms): StoreAnswer<List<Long>> =
        answer(StoreCall.FIND) {
            rows.filterValues { it.isMessage(sms) && it.box in SENT_SIDE }.keys.toList()
        }

    override fun setBox(
        ref: MessageRef,
        sms: OutgoingSms,
        box: MessageBox,
        subId: Int?,
    ): Boolean {
        val asked = allows(StoreCall.SET_BOX) && ref.kind == MessageKind.SMS && box in SENT_SIDE - MessageBox.QUEUED
        val row = rows[ref.id]?.takeIf { asked && it.isMessage(sms) && it.box in SENT_SIDE }
        row?.box = box
        if (subId != null) row?.subId = subId
        return row != null
    }

    override fun delete(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean> =
        // A refused delete leaves the row, and says it is still there.
        answer(StoreCall.DELETE, whenRefused = StoreAnswer.Rows(false)) {
            require(ref.kind == MessageKind.SMS)
            if (rows[ref.id]?.isMessage(sms) == true) rows.remove(ref.id)
            true
        }

    override fun outboxRows(): StoreAnswer<List<OutboxRow>> =
        answer(StoreCall.OUTBOX) {
            rows
                .filterValues { it.box == MessageBox.OUTBOX }
                .map { (id, row) -> OutboxRow(MessageRef(MessageKind.SMS, id), row.dateMs) }
        }

    override fun drafts(): StoreAnswer<List<StoreDraft>> =
        answer(StoreCall.DRAFTS) {
            rows
                .filterValues { it.box == MessageBox.DRAFT }
                .map { (id, row) -> StoreDraft(id, row.threadId, row.address, row.body, row.dateMs, row.subId) }
                .sortedByDescending { it.dateMs }
        }

    override fun deleteDraft(
        ref: MessageRef,
        sms: OutgoingSms,
    ): StoreAnswer<Boolean> =
        answer(StoreCall.DELETE_DRAFT, whenRefused = StoreAnswer.Rows(false)) {
            require(ref.kind == MessageKind.SMS)
            val row = rows[ref.id]
            if (row?.box == MessageBox.DRAFT && row.isMessage(sms)) rows.remove(ref.id)
            rows[ref.id]?.let { it.box != MessageBox.DRAFT || !it.isMessage(sms) } ?: true
        }

    /** A draft as another app leaves it. */
    fun leaveDraft(
        address: String,
        body: String,
        dateMs: Long,
        threadId: Long? = null,
    ): Long {
        val id = (rows.keys.maxOrNull() ?: 0) + 1
        rows[id] = FakeRow(address, body, dateMs, null, MessageBox.DRAFT, threadId)
        return id
    }

    private fun allows(call: StoreCall): Boolean {
        calls += call
        beforeCall(call)
        return hasAccess && call !in refused
    }

    private fun <T> answer(
        call: StoreCall,
        whenRefused: StoreAnswer<T> = StoreAnswer.Failed,
        ask: () -> T,
    ): StoreAnswer<T> {
        val allowed = allows(call)
        return when {
            !hasAccess -> StoreAnswer.NoAccess
            allowed -> runCatching { StoreAnswer.Rows(ask()) }.getOrDefault(StoreAnswer.Failed)
            else -> whenRefused
        }
    }
}
