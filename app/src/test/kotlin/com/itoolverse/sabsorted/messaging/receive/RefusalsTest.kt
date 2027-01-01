package com.itoolverse.sabsorted.messaging.receive

import android.provider.Telephony
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ACTION = Telephony.Sms.Intents.SMS_REJECTED_ACTION

class RefusalsTest {
    private val alerts = FakeMessageAlerts()
    private val refusals = Refusals { alerts }

    @Test
    fun aRefusalForLackOfSpaceIsAlerted() {
        refusals.refused(ACTION, Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)

        assertEquals(listOf(AlertKey.Problem(ProblemKind.STORAGE_REFUSED)), alerts.problems)
    }

    @Test
    fun anyOtherReasonDoesNothing() {
        listOf(-1, 2, 4, 5, 10).forEach { refusals.refused(ACTION, it) }

        assertEquals(emptyList<AlertKey.Problem>(), alerts.problems)
    }

    @Test
    fun anotherActionIsNothing() {
        refusals.refused("made.up", Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)
        refusals.refused(null, 2)

        assertEquals(emptyList<AlertKey.Problem>(), alerts.problems)
    }

    @Test
    fun nothingGetsOutWhenTheAlertFails() {
        Refusals { error("made-up failure") }
            .refused(ACTION, Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)
    }

    @Test
    fun onlyAClearNoCountsAsARoleNotHeld() {
        assertTrue(isRoleHeld { true })
        assertFalse(isRoleHeld { false })
        assertTrue(isRoleHeld { null })
        assertTrue(isRoleHeld { error("made-up failure") })
    }

    // Since Android 11 the name of another SMS app is hidden from this one, and comes as null.
    @Test
    fun whereAndroidHasRolesTheNameOfTheSmsAppIsNotAsked() {
        assertEquals(false, smsRoleOf(sdk = 29, own = "our.app", role = { false }, named = { error("not asked") }))
        assertEquals(true, smsRoleOf(sdk = 37, own = "our.app", role = { true }, named = { null }))
        assertNull(smsRoleOf(sdk = 30, own = "our.app", role = { null }, named = { "other.app" }))
    }

    @Test
    fun beforeRolesTheNameOfTheSmsAppTells() {
        val named = listOf("our.app", "other.app", null)

        val told = named.map { smsRoleOf(sdk = 28, own = "our.app", role = { error("no roles") }, named = { it }) }

        assertEquals(listOf(true, false, null), told)
    }
}
