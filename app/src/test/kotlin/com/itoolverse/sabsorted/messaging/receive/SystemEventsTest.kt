package com.itoolverse.sabsorted.messaging.receive

import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val CHANGED = Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED

class SystemEventsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val done = mutableListOf<String>()
    private val phone = FakePhoneState()
    private val alerts = FakeMessageAlerts()
    private val lost = AlertKey.Problem(ProblemKind.ROLE_LOST)

    private val events by lazy {
        val reduced = ReducedState(EndRecordFile(File(folder.root, "ends")), { NOW }, 7, { 1 }, { 1 })
        val start = MessagingStart(reduced, {}, {}) { done.add(it.word) }
        SystemEvents({ start }, phone) { alerts }
    }

    private fun on(
        action: String?,
        isSmsApp: Boolean? = null,
    ) = runBlocking { events.on(action, isSmsApp) }

    @Test
    fun aStartOfThePhoneOrAnUpdateStartsTheApp() {
        on(Intent.ACTION_BOOT_COMPLETED)
        assertEquals(StartStepName.entries.size - 1, done.size)

        done.clear()
        on(Intent.ACTION_MY_PACKAGE_REPLACED)
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun theReceiverIsToldOnceTheMissedAlertsAreOut() {
        runBlocking { events.on(Intent.ACTION_BOOT_COMPLETED, null) { done.add("told") } }

        assertEquals("told", done[done.indexOf("missed") + 1])
    }

    @Test
    fun aSetClockRunsTheChecks() {
        on(Intent.ACTION_BOOT_COMPLETED)
        done.clear()

        on(Intent.ACTION_TIME_CHANGED)

        assertEquals(listOf("clock", "floor", "missed"), done)
    }

    @Test
    fun theRoleLostIsToldOnceAndNothingElseIsDone() {
        runBlocking { phone.update { it.copy(hadRole = true) } }

        on(CHANGED, false)

        assertEquals(listOf(lost), alerts.problems)
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun anAppThatNeverHadTheRoleSaysNothing() {
        on(CHANGED, false)

        assertEquals(emptyList<AlertKey>(), alerts.problems)
    }

    @Test
    fun theRoleBackTakesTheWarningAwayAndStarts() {
        on(CHANGED, true)

        assertEquals(listOf<AlertKey>(lost), alerts.removed)
        assertEquals(StartStepName.entries.size - 1, done.size)
    }

    @Test
    fun anythingElseIsNothing() {
        on("made.up.ACTION")
        on(null)
        on(CHANGED, null)

        assertEquals(emptyList<String>(), done)
    }
}
