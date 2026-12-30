package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.store.NewSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val SMS = NewSms("+91 00000 12345", "Made-up message.", 2_000, 1_000, 1)

class FakeReceiveStoreTest {
    private val store = FakeReceiveStore()

    @Test
    fun aRemovedIdComesBack() {
        val id = store.insert(SMS)
        store.remove(store.smsRef(id))

        assertEquals(id, store.insert(SMS))
    }

    @Test
    fun itRefusesWithoutTheRoleAndCanThrowOnce() {
        store.onCall = { if (it == "setSeen") store.ready = false }
        val id = store.insert(SMS)

        assertTrue(!store.setSeen(store.smsRef(id), 2_000, true))
        assertEquals(0L, store.insert(SMS))

        store.onCall = {}
        store.ready = true
        store.throwNext = 1
        assertThrows(IllegalStateException::class.java) { store.insert(SMS) }
        assertTrue(store.insert(SMS) > 0)
    }
}
