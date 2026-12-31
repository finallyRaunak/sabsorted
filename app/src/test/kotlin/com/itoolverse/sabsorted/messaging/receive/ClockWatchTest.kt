package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.settings.ClockStep
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val HOUR = 3_600_000L

class ClockWatchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val phone = FakePhoneState()
    private var now = NOW
    private var highest = HighestIds(10, 4)
    private var elapsed = 1_000L

    private fun note() =
        runBlocking {
            val noted = File(folder.root, "clock_note")
            ClockWatch(phone, noted, { highest }, { now }, { elapsed }, { 3 }).note()
        }

    private fun state() = runBlocking { phone.state.first() }

    @Test
    fun theLastTimeSeenIsNoted() {
        note()

        assertEquals(NOW, state().lastSeenMs)
        assertNull(state().clockStep)
    }

    @Test
    fun aStepBackOfMoreThanAnHourKeepsTheIdsNotedBeforeIt() {
        note()
        now = NOW - 2 * HOUR
        highest = HighestIds(12, 4)

        note()

        assertEquals(ClockStep(NOW - 2 * HOUR, NOW, 1_000, 3, 10, 4), state().clockStep)
        assertEquals(NOW - 2 * HOUR, state().lastSeenMs)
    }

    @Test
    fun anHourIsNoStepAndNeitherIsAStepForward() {
        note()
        now = NOW - HOUR
        note()
        now = NOW + 30 * HOUR
        note()

        assertNull(state().clockStep)
    }

    @Test
    fun aSecondStepWithinADayKeepsTheLowerIds() {
        note()
        now = NOW - 2 * HOUR
        highest = HighestIds(15, 6)
        note()
        now = NOW - 5 * HOUR

        note()

        assertEquals(10L, state().clockStep?.highestSms)
        assertEquals(4L, state().clockStep?.highestMms)
    }

    @Test
    fun twoNotesAtOnceLoseNoIds() =
        runBlocking {
            note()
            now = NOW - 2 * HOUR
            val gate = CompletableDeferred<Unit>()
            val noted = File(folder.root, "clock_note")
            val slow = ClockWatch(phone, noted, { gate.await().let { HighestIds(12, 4) } }, { now }, { elapsed }, { 3 })
            val fast = ClockWatch(phone, noted, { HighestIds(20, 4) }, { now }, { elapsed }, { 3 })

            val first = launch(start = CoroutineStart.UNDISPATCHED) { slow.note() }
            val second = launch(start = CoroutineStart.UNDISPATCHED) { fast.note() }
            gate.complete(Unit)
            first.join()
            second.join()

            assertEquals(10L, state().clockStep?.highestSms)
        }
}
