package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.DownloadRow
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.OperationRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.OperationType
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.RESULT_WAIT_WORK
import kotlinx.coroutines.runBlocking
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

    private fun sleepThenSettle(
        passed: Long,
        asleep: Long,
    ): List<SendState> {
        phone.world.radio.slept += asleep * ONE_MINUTE
        return stateAfter(passed)
    }

    @Test
    fun aSleepingPhoneIsStillWaitedFor() =
        phone.use {
            handOver(1)

            assertEquals(listOf(SendState.SENDING), sleepThenSettle(passed = 36, asleep = 26))
            // Just under 25: the second after the hand-over counts.
            assertEquals(24, jobDelayMinutes())
            assertEquals(listOf(SendState.SENDING), stateAfter(20))
            // Five minutes are left, and the job is not set for less than a quarter of an hour.
            assertEquals(15, jobDelayMinutes())
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(6))
        }

    @Test
    fun sixHoursEndTheWaitHoweverLongThePhoneSlept() =
        phone.use {
            handOver(1)

            assertEquals(listOf(SendState.SENDING), sleepThenSettle(passed = 350, asleep = 349))
            assertEquals(9, jobDelayMinutes())
            assertEquals(listOf(SendState.UNKNOWN), sleepThenSettle(passed = 11, asleep = 11))
        }

    @Test
    fun aNewProcessKnowsHowLongThePhoneWasAwake() =
        phone.use {
            handOver(1)
            phone.world.radio.slept += 30 * ONE_MINUTE
            phone.world.radio.elapsed += 30 * ONE_MINUTE
            phone.restart()

            assertEquals(listOf(SendState.SENDING), stateAfter(34))
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(2))
        }

    private fun answer(
        index: Int,
        afterMinutes: Long,
    ) {
        phone.world.radio.elapsed += afterMinutes * ONE_MINUTE
        phone.answer(index, RESULT_ACCEPTED)
    }

    @Test
    fun oneThatHasItsAnswerIsNotWaitedBehind() =
        phone.use {
            (1..5).forEach(::handOver)
            (0..3).forEach { answer(it, 0) }

            assertEquals(SendState.UNKNOWN, stateAfter(36).last())
        }

    @Test
    fun oneBehindAnAnswerIsWaitedForFromThatAnswer() =
        phone.use {
            (1..5).forEach(::handOver)
            answer(0, 30)
            (1..3).forEach { answer(it, 0) }

            assertEquals(SendState.SENDING, stateAfter(30).last())
            assertEquals(SendState.UNKNOWN, stateAfter(6).last())
        }

    @Test
    fun aLostResultIsNotHeldUpByTheAnsweredBeforeIt() =
        phone.use {
            (1..13).forEach(::handOver)
            (0..11).forEach { answer(it, 0) }

            assertEquals(SendState.UNKNOWN, stateAfter(36).last())
        }

    private fun askedFor(
        number: Int,
        subId: Int,
        state: DownloadState = DownloadState.MMS_DOWNLOADING,
        errorCode: String? = null,
    ) = runBlocking {
        val id = 900L + number
        phone.world.databasesThere.user { db ->
            val operation =
                OperationRow(
                    id,
                    OperationType.MMS_DOWNLOAD,
                    OperationState.RUNNING,
                    "made-up",
                    0,
                    0,
                    errorCode = errorCode,
                )
            db.downloads().insertOperation(operation)
            db.downloads().insert(
                DownloadRow(
                    operationId = id,
                    providerId = id,
                    transactionId = "made-up $number",
                    contentLocation = "made-up location",
                    simSubId = subId,
                    state = state,
                    expiresAt = null,
                    askedElapsed = phone.world.radio.elapsed,
                    bootCount = phone.world.radio.boot,
                ),
            )
        }
        phone.world.radio.elapsed += 1_000
    }

    @Test
    fun aDownloadOfTheOtherSimIsWaitedBehind() =
        phone.use {
            askedFor(1, subId = 2)
            handOver(1)

            assertEquals(listOf(SendState.SENDING), stateAfter(36))
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(35))
        }

    @Test
    fun fourDownloadsOfTheSameSimAreWaitedBehind() =
        phone.use {
            (1..4).forEach { askedFor(it, subId = 1) }
            handOver(1)

            assertEquals(listOf(SendState.SENDING), stateAfter(36))
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(35))
        }

    @Test
    fun aDownloadWhoseResultWeGaveUpOnMayStillBeHeldByAndroid() =
        phone.use {
            askedFor(1, subId = 2, state = DownloadState.MMS_WAITING)
            phone.world.radio.elapsed += 11 * ONE_MINUTE
            handOver(1)

            assertEquals(listOf(SendState.SENDING), stateAfter(36))
            // It was asked for 11 minutes before, so Android is done with it that much sooner.
            assertEquals(listOf(SendState.UNKNOWN), stateAfter(24))
        }

    @Test
    fun aDownloadLongGivenUpOrAnsweredHoldsUpNothing() =
        phone.use {
            askedFor(1, subId = 2, state = DownloadState.MMS_WAITING)
            askedFor(2, subId = 2, state = DownloadState.MMS_FAILED, errorCode = "fetch")
            phone.world.radio.elapsed += 120 * ONE_MINUTE
            handOver(1)

            assertEquals(listOf(SendState.UNKNOWN), stateAfter(36))
        }

    @Test
    fun aWaitThatIsOverIsNotPushedBackByALaterMessage() =
        phone.use {
            handOver(1)
            // The job has not run, though the wait is over.
            phone.world.radio.elapsed += 40 * ONE_MINUTE
            handOver(2)

            assertEquals(1, jobDelayMinutes())
        }
}
