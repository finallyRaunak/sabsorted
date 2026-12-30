package com.itoolverse.sabsorted.messaging.receive

import android.provider.Telephony
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private const val ACTION = Telephony.Sms.Intents.SMS_REJECTED_ACTION

class RefusalsTest {
    private val alerts = FakeMessageAlerts()
    private val others = AtomicInteger()
    private val refusals = Refusals({ alerts }, others)

    @Test
    fun aRefusalForLackOfSpaceIsAlerted() {
        refusals.refused(ACTION, Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)

        assertEquals(listOf(AlertKey.Problem(ProblemKind.STORAGE_REFUSED)), alerts.problems)
        assertEquals(0, others.get())
    }

    @Test
    fun anyOtherReasonIsOnlyCounted() {
        listOf(-1, 2, 4, 5, 10).forEach { refusals.refused(ACTION, it) }

        assertEquals(emptyList<AlertKey.Problem>(), alerts.problems)
        assertEquals(5, others.get())
    }

    @Test
    fun anotherActionIsNothing() {
        refusals.refused("made.up", Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)
        refusals.refused(null, 2)

        assertEquals(emptyList<AlertKey.Problem>(), alerts.problems)
        assertEquals(0, others.get())
    }

    @Test
    fun nothingGetsOutWhenTheAlertFails() {
        Refusals({ error("made-up failure") }, others)
            .refused(ACTION, Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY)
    }

    @Test
    fun theRoleIsNotHeldOnlyWhenAnotherAppIsNamed() {
        assertTrue(isRoleHeld("our.app") { "our.app" })
        assertFalse(isRoleHeld("our.app") { "other.app" })
        assertTrue(isRoleHeld("our.app") { null })
        assertTrue(isRoleHeld("our.app") { error("made-up failure") })
    }
}
