package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.fake.FakeSendStore
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeSendStoreTest : SendStoreContract() {
    override val store = FakeSendStore()

    override fun boxOf(id: Long) = store.rows[id]?.box

    override fun loseAccess() {
        store.hasAccess = false
    }

    override fun leaveDraft(sms: OutgoingSms) = store.leaveDraft(sms.address, sms.body, sms.dateMs)

    override fun loseTheInsertAnswer() {
        store.losesInsertAnswer = true
    }

    @Test
    fun accessCanBeLostBetweenTwoCalls() {
        store.beforeCall = { if (it == StoreCall.FIND) store.hasAccess = false }
        store.insertFailed(sms())

        assertTrue(store.find(sms()) === StoreAnswer.NoAccess)
    }

    @Test
    fun aRefusedCallDoesNothing() {
        val id = store.insertFailed(sms())
        store.refused += listOf(StoreCall.INSERT, StoreCall.DELETE)

        assertEquals(0L, store.insertFailed(sms()))
        assertEquals(false, store.delete(ref(id), sms()).value())
        assertEquals(1, store.rows.size)
    }
}
