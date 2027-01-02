package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.settings.BinStep
import com.itoolverse.sabsorted.data.settings.ClockJump
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** Each row of the clock table of the data model (DATA-37). */
class ClockJumpTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val phone = FakePhoneState()
    private var now = NOW
    private var elapsed = 10 * DAY
    private var boot = 3

    private fun note(): Boolean =
        runBlocking {
            val noted = File(folder.root, "clock_note")
            ClockWatch(phone, noted, { ids }, { now }, { elapsed }, { boot }).note()
        }

    // Null where a test notes hundreds of times: then no file of ids is written, and flushed, each time.
    private var ids: HighestIds? = HighestIds(1, 1)

    private fun clearHold() = runBlocking { phone.update { it.copy(jump = null) } }

    // A phone with no hold and no step added up.
    private fun clearForward() = runBlocking { phone.update { it.copy(jump = null, forwardStepsMs = 0) } }

    private fun state() = runBlocking { phone.state.first() }

    /** Time goes by as it should, and then the clock is set [jumpedBy] further. */
    private fun later(
        passed: Long,
        jumpedBy: Long = 0,
    ) {
        elapsed += passed
        now += passed + jumpedBy
        note()
    }

    private fun restarted(
        passed: Long,
        jumpedBy: Long = 0,
    ) {
        boot++
        elapsed = HOUR
        now += passed + jumpedBy
        note()
    }

    private fun isUntouched() = state().jump == null && !state().purgeSuspended && state().binStep == null

    @Test
    fun `time since boot is noted with the last time seen`() {
        note()

        assertEquals(elapsed, state().lastSeenElapsedMs)
        assertEquals(boot, state().lastSeenBoot)
        assertTrue(isUntouched())
    }

    @Test
    fun `a clock that only went on is no jump however long the app did not run`() {
        note()

        later(40 * DAY)
        later(3 * DAY, jumpedBy = MINUTE)
        later(DAY, jumpedBy = -MINUTE)

        assertTrue(isUntouched())
    }

    @Test
    fun `more than seven days later suspends automatic removal and starts a hold`() {
        note()

        later(HOUR, jumpedBy = 8 * DAY)

        assertTrue(state().purgeSuspended)
        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `one to seven days later starts a hold`() {
        note()

        later(HOUR, jumpedBy = 2 * DAY)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
        assertFalse(state().purgeSuspended)
        assertNull(state().binStep)
    }

    @Test
    fun `less than a day later changes nothing`() {
        note()

        later(HOUR, jumpedBy = 20 * HOUR)

        assertTrue(isUntouched())
    }

    @Test
    fun `exactly a day later starts a hold, and a millisecond less does not`() {
        note()
        later(0, jumpedBy = DAY - 1)
        assertNull(state().jump)

        clearForward()
        later(0, jumpedBy = DAY)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `exactly a day after a restart starts a hold`() {
        note()

        restarted(DAY)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `exactly seven days later holds, and a millisecond more suspends`() {
        note()
        later(0, jumpedBy = 7 * DAY)
        assertFalse(state().purgeSuspended)
        assertEquals(ClockJump(now, elapsed, boot), state().jump)

        clearForward()
        later(0, jumpedBy = 7 * DAY + 1)

        assertTrue(state().purgeSuspended)
    }

    @Test
    fun `small steps forward add up to a day and then start a hold`() {
        note()

        later(HOUR, jumpedBy = 12 * HOUR)
        later(40 * DAY)
        assertNull(state().jump)
        later(HOUR, jumpedBy = 12 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
        assertFalse(state().purgeSuspended)
    }

    @Test
    fun `steps within the tolerance are not added up`() {
        note()
        later(0, jumpedBy = DAY - MINUTE)

        repeat(5) { later(HOUR, jumpedBy = MINUTE) }

        assertNull(state().jump)
    }

    @Test
    fun `small steps add up across a restart between them`() {
        note()
        later(HOUR, jumpedBy = 12 * HOUR)
        restarted(HOUR)

        later(HOUR, jumpedBy = 12 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `once a hold is cleared the adding starts again`() {
        note()
        later(HOUR, jumpedBy = DAY)
        clearHold()

        later(HOUR, jumpedBy = 12 * HOUR)
        assertNull(state().jump)
        later(HOUR, jumpedBy = 12 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `small steps that add up to more than seven days suspend, once`() {
        note()
        repeat(7) { later(0, jumpedBy = DAY - HOUR) }
        assertFalse(state().purgeSuspended)
        later(0, jumpedBy = DAY - HOUR)
        assertTrue(state().purgeSuspended)

        // The person confirms, and one more small step comes while the hold still runs.
        runBlocking { phone.update { it.copy(purgeSuspended = false) } }
        later(HOUR, jumpedBy = HOUR)

        assertFalse(state().purgeSuspended)
    }

    @Test
    fun `a step whose note did not get into the phone state is counted once`() {
        note()
        later(HOUR, jumpedBy = 6 * HOUR)
        phone.writable = false
        later(HOUR, jumpedBy = 10 * HOUR)
        phone.writable = true

        assertTrue(note())
        assertNull(state().jump)
        later(HOUR, jumpedBy = 8 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `a clock that swings back and forth by hours and ends right does not suspend`() {
        note()

        repeat(9) {
            later(HOUR, jumpedBy = -20 * HOUR)
            later(HOUR, jumpedBy = 20 * HOUR)
        }

        assertFalse(state().purgeSuspended)
        assertEquals(20 * HOUR, state().forwardStepsMs)
    }

    @Test
    fun `small swings back and forth never add up to a hold`() {
        ids = null
        note()

        repeat(720) {
            later(0, jumpedBy = -2 * MINUTE)
            // Each hold of a step back is over and cleared by the next run.
            clearHold()
            later(0, jumpedBy = 2 * MINUTE)
        }

        assertNull(state().jump)
        assertFalse(state().purgeSuspended)
    }

    @Test
    fun `a step back comes off the sum and what stays ahead still holds`() {
        note()
        later(0, jumpedBy = 20 * HOUR)
        later(0, jumpedBy = -10 * HOUR)
        assertEquals(ClockJump(now, elapsed, boot), state().jump)
        clearHold()
        later(0, jumpedBy = 13 * HOUR)
        assertNull(state().jump)

        later(0, jumpedBy = HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `a step back is not counted below nothing`() {
        note()
        later(0, jumpedBy = -5 * DAY)
        clearHold()

        later(0, jumpedBy = 12 * HOUR)
        later(0, jumpedBy = 12 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    // Whatever the mix: without a hold, the clock is less than a day ahead of where the last hold left it.
    @Test
    fun `no mix of steps gets a day ahead without a hold`() {
        ids = null
        repeat(30) { seed ->
            clearForward()
            note()
            val random = Random(seed)
            var ahead = 0L
            repeat(20) {
                val step = random.nextLong(-30, 31) * HOUR
                later(0, jumpedBy = step)
                ahead += step
                assertTrue("seed $seed", state().jump != null || ahead < DAY)
                if (state().jump != null && random.nextBoolean()) {
                    later(DAY)
                    clearHold()
                    ahead = 0
                }
            }
        }
    }

    @Test
    fun `a sum of exactly seven days does not suspend, and the next step does`() {
        note()
        repeat(7) { later(0, jumpedBy = DAY) }
        assertFalse(state().purgeSuspended)

        later(0, jumpedBy = 2 * MINUTE)

        assertTrue(state().purgeSuspended)
    }

    @Test
    fun `earlier starts a hold and stores the step back`() {
        note()
        val before = now

        later(HOUR, jumpedBy = -3 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
        assertEquals(BinStep(now, before + HOUR, elapsed, boot), state().binStep)
    }

    @Test
    fun `a step back of less than a minute is an ordinary correction`() {
        note()

        later(0, jumpedBy = -MINUTE + 1)

        assertTrue(isUntouched())
    }

    @Test
    fun `any further jump starts the hold again`() {
        note()
        later(HOUR, jumpedBy = 2 * DAY)

        // Under a day since the last note, so the jump itself starts no hold.
        later(20 * HOUR, jumpedBy = 2 * HOUR)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `a jump of more than seven days starts a hold that runs again too`() {
        note()
        later(HOUR, jumpedBy = 2 * DAY)

        later(23 * HOUR, jumpedBy = 30 * DAY)

        assertTrue(state().purgeSuspended)
        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `a hold is left as it is while time only goes on`() {
        note()
        later(HOUR, jumpedBy = 2 * DAY)
        val held = state().jump

        later(5 * HOUR)
        restarted(HOUR)

        assertEquals(held, state().jump)
    }

    @Test
    fun `after a restart the clock alone tells`() {
        note()

        restarted(2 * DAY)

        assertEquals(ClockJump(now, elapsed, boot), state().jump)
    }

    @Test
    fun `after several steps back the lowest and the first are kept`() {
        note()
        val first = now
        later(0, jumpedBy = -5 * DAY)
        val lowest = now

        later(3 * HOUR, jumpedBy = -HOUR)

        assertEquals(lowest, state().binStep?.toMs)
        assertEquals(first, state().binStep?.fromMs)
    }

    @Test
    fun `a step back is to be corrected for once the clock moves forward against time since boot`() {
        note()
        later(0, jumpedBy = -3 * DAY)

        later(HOUR)
        assertFalse(checkNotNull(state().binStep).isToCorrect)
        later(HOUR, jumpedBy = DAY)

        assertTrue(checkNotNull(state().binStep).isToCorrect)
    }

    @Test
    fun `after a restart any time after the last seen is a forward step`() {
        note()
        later(0, jumpedBy = -3 * DAY)

        restarted(MINUTE)

        assertTrue(checkNotNull(state().binStep).isToCorrect)
    }

    // Too little to count as a step back, and it is no step forward.
    @Test
    fun `after a restart a clock a few seconds earlier is no correction`() {
        note()
        later(0, jumpedBy = -3 * DAY)

        restarted(0, jumpedBy = -MINUTE / 2)

        assertFalse(checkNotNull(state().binStep).isToCorrect)
    }

    @Test
    fun `a hold is over after a day by time since boot and by the clock after a restart`() {
        val jump = ClockJump(NOW, 10 * HOUR, 3)

        assertFalse(jump.isOver(NOW + 2 * DAY, 10 * HOUR + DAY - 1, 3))
        assertTrue(jump.isOver(NOW, 10 * HOUR + DAY, 3))
        assertFalse(jump.isOver(NOW + DAY - 1, 2 * DAY, 4))
        assertTrue(jump.isOver(NOW + DAY, HOUR, 4))
    }

    @Test
    fun `a note that could not be saved says so`() {
        note()
        phone.writable = false

        assertFalse(note())
    }

    @Test
    fun `after a restart a forward step that falls short is still a correction, and the step stays`() {
        note()
        val from = now
        later(0, jumpedBy = -100 * DAY)

        restarted(HOUR, jumpedBy = 70 * DAY)

        val step = checkNotNull(state().binStep)
        assertTrue(step.isToCorrect)
        assertEquals(from, step.fromMs)
    }

    @Test
    fun `a forward step later in the boot after a restart is a correction too`() {
        note()
        later(0, jumpedBy = -100 * DAY)
        restarted(HOUR)
        later(HOUR, jumpedBy = 70 * DAY)

        assertTrue(checkNotNull(state().binStep).isToCorrect)
    }

    // Probe p8 of the review.
    @Test
    fun `a further step back keeps a correction that is due`() {
        note()
        later(0, jumpedBy = -100 * DAY)
        restarted(HOUR, jumpedBy = 70 * DAY)

        later(HOUR, jumpedBy = -5 * MINUTE)

        assertTrue(checkNotNull(state().binStep).isToCorrect)
    }

    // Probe p9.
    @Test
    fun `a step of the same boot that is partly undone is a correction and stays`() {
        note()
        val from = now
        later(0, jumpedBy = -100 * DAY)

        later(HOUR, jumpedBy = 70 * DAY)

        val step = checkNotNull(state().binStep)
        assertTrue(step.isToCorrect)
        assertEquals(from, step.fromMs)
    }

    @Test
    fun `a step back is no correction, also after a restart`() {
        note()
        later(0, jumpedBy = -3 * DAY)

        later(HOUR, jumpedBy = -HOUR)
        assertFalse(checkNotNull(state().binStep).isToCorrect)

        restarted(0, jumpedBy = -HOUR)
        assertFalse(checkNotNull(state().binStep).isToCorrect)
    }
}
