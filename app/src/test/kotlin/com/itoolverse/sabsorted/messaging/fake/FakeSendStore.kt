package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

private val SENT_SIDE = setOf(MessageBox.SENT, MessageBox.OUTBOX, MessageBox.FAILED, MessageBox.QUEUED)

class FakeRow(
    val address: String,
    val body: String,
    val dateMs: Long,
    val subId: Int?,
    var box: MessageBox,
) {
    fun isMessage(sms: OutgoingSms) = address == sms.address && body == sms.body && dateMs == sms.dateMs
}

enum class StoreCall { INSERT, FIND, SET_BOX, DELETE, OUTBOX }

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
    private var lastId = 0L

    fun put(
        sms: OutgoingSms,
        box: MessageBox,
    ): Long {
        lastId += 1
        rows[lastId] = FakeRow(sms.address, sms.body, sms.dateMs, sms.subId, box)
        return lastId
    }

    override fun insertFailed(sms: OutgoingSms): Long = if (allows(StoreCall.INSERT)) put(sms, MessageBox.FAILED) else 0

    override fun find(sms: OutgoingSms): StoreAnswer<List<Long>> =
        answer(StoreCall.FIND) {
            rows.filterValues { it.isMessage(sms) && it.subId == sms.subId && it.box in SENT_SIDE }.keys.toList()
        }

    override fun setBox(
        ref: MessageRef,
        dateMs: Long,
        box: MessageBox,
    ): Boolean {
        val asked = allows(StoreCall.SET_BOX) && ref.kind == MessageKind.SMS && box in SENT_SIDE - MessageBox.QUEUED
        val row = rows[ref.id]?.takeIf { asked && it.dateMs == dateMs && it.box in SENT_SIDE }
        row?.box = box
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

    override fun outboxRows(): StoreAnswer<List<MessageRef>> =
        answer(StoreCall.OUTBOX) {
            rows.filterValues { it.box == MessageBox.OUTBOX }.keys.map { MessageRef(MessageKind.SMS, it) }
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
