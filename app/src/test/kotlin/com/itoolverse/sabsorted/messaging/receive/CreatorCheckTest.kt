package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val OWN = "com.itoolverse.sabsorted"

class CreatorCheckTest {
    private val phone = FakePhoneState()
    private val store = FakeReceiveStore()

    private fun check(ref: MessageRef) = runBlocking { CreatorCheck({ store }, phone, OWN).check(ref) }

    private fun state() = runBlocking { phone.state.first() }

    private fun sms(creator: String?) = store.smsRef(store.android.addSms("body" to "hi", "creator" to creator))

    @Test
    fun aStoreThatNamesUsIsTrustedForItsKindAlone() {
        check(sms(OWN))

        assertEquals(true, state().isSmsCreatorTrusted)
        assertNull(state().isMmsCreatorTrusted)

        check(MessageRef(MessageKind.MMS, store.android.addMms("date" to 1, "creator" to OWN)))
        assertEquals(true, state().isMmsCreatorTrusted)
    }

    @Test
    fun aStoreThatWritesAnotherCreatorIsNotTrusted() {
        check(sms("com.android.phone"))

        assertEquals(false, state().isSmsCreatorTrusted)
    }

    @Test
    fun itIsReadBackOnce() {
        check(sms(OWN))
        check(sms("other.app"))

        assertEquals(true, state().isSmsCreatorTrusted)
    }

    @Test
    fun noAnswerDecidesNothing() {
        check(sms(null))

        assertNull(state().isSmsCreatorTrusted)
    }
}
