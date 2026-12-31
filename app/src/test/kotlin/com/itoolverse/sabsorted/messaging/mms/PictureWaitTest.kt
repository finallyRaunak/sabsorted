package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.RESULT_WAIT_WORK
import org.junit.Assert.assertEquals
import org.junit.Test

private const val ONE_MINUTE = 60_000L

/** Android waits up to 30 minutes for a network, four requests of a SIM at once, one SIM after the other. */
class PictureWaitTest {
    private val phone = PictureWorld()

    private fun handOver(
        number: Int,
        subId: Int = 1,
    ) {
        val chat = "made-up chat $number"
        phone.draft("made up words", chat = chat)
        phone.attach(chat = chat)
        phone.send(chat = chat, subId = subId)
        // No two hand-overs of a phone are at the same moment.
        phone.world.radio.elapsed += 1_000
    }

    private fun stateAfter(minutes: Long): List<SendState> {
        phone.world.waitRunsOut(minutes * ONE_MINUTE)
        return phone.sends().sortedBy { it.messageDateMs }.map { it.state }
    }

    private fun jobDelayMinutes() =
        phone.world.work.jobs
            .getValue(RESULT_WAIT_WORK)
            .workSpec.initialDelay / ONE_MINUTE

    @Test
    fun aPictureMessageIsWaitedForLongerThanAndroidWaits() =
        phone.use {
            handOver(1)

            assertEquals(35, jobDelayMinutes())
            assertEquals(listOf(SendState.SENDING), stateAfter(34))
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(2))
        }

    @Test
    fun theFifthOfASimWaitsBehindTheFourBeforeIt() =
        phone.use {
            (1..5).forEach(::handOver)

            val after = stateAfter(36)
            assertEquals(List(4) { SendState.UNKNOWN } + SendState.SENDING, after)
            assertEquals(SendState.SENDING, stateAfter(33).last())
            assertEquals(SendState.UNKNOWN, stateAfter(2).last())
        }

    @Test
    fun oneOfTheOtherSimWaitsForThoseBeforeIt() =
        phone.use {
            phone.own = mapOf(1 to ME, 2 to ME)
            handOver(1)
            handOver(2, subId = 2)

            assertEquals(listOf(SendState.UNKNOWN, SendState.SENDING), stateAfter(36))
            assertEquals(listOf(SendState.UNKNOWN, SendState.UNKNOWN), stateAfter(35))
        }
}
