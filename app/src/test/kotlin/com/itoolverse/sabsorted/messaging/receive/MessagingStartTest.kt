package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.hand.End
import com.itoolverse.sabsorted.messaging.hand.EndRecordFile
import com.itoolverse.sabsorted.messaging.hand.ReducedState
import com.itoolverse.sabsorted.messaging.hand.Step
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private val REF = MessageRef(MessageKind.SMS, 1)

class MessagingStartTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val done = mutableListOf<String>()
    private var failing: StartStepName? = null
    private var error: Throwable = IllegalStateException("made up")
    private val errors = mutableListOf<Throwable>()

    private val record by lazy { EndRecordFile(File(folder.root, "ends")) }

    private val start by lazy {
        val reduced = ReducedState(record, { NOW }, 7, { 1 }, { 1_000 })
        MessagingStart(reduced, { done.add("sort") }) {
            done.add(it.word)
            if (it == failing) {
                errors.add(error)
                throw error
            }
        }
    }

    private fun run(reason: StartReason = StartReason.PROCESS) = runBlocking { start.run(reason) }

    private fun received(ref: MessageRef? = REF) = runBlocking { start.received(ref) }

    private val whole = StartStepName.entries.map { it.word }

    @Test
    fun aStartTakesTheStepsInOrder() {
        run()

        assertEquals(
            listOf(
                "held",
                "reserve",
                "clock",
                "floor",
                "missed",
                "sends",
                "downloads",
                "data-start",
                "snapshot",
                "after-sorting",
                "storage",
            ),
            done,
        )
    }

    @Test
    fun aStartForAMessageSortsItAfterTheMissedAlertsAndBeforeTheRest() {
        received()

        assertEquals(whole.take(5) + "sort" + whole.drop(5), done)
    }

    @Test
    fun aStartIsMadeOnceInAProcess() {
        run()
        done.clear()

        run()
        received()

        assertEquals(listOf("sort", "clock", "storage"), done)
    }

    @Test
    fun aMessageHeldLaterIsTriedAtOnce() {
        run()
        done.clear()

        received(null)

        assertEquals(listOf("held", "clock", "storage"), done)
    }

    @Test
    fun theRoleBackRunsItAllAgainAndASetClockTheChecks() {
        run()
        done.clear()

        run(StartReason.TIME_SET)
        assertEquals(listOf("clock", "floor", "missed"), done)
        done.clear()

        run(StartReason.ROLE_REGAINED)
        assertEquals(whole, done)
    }

    @Test
    fun aSecondStartWaitsForTheOneThatRuns() =
        runTest {
            val held = CompletableDeferred<Unit>()
            val reduced = ReducedState(record, { NOW }, 7, { 1 }, { 1_000 })
            val slow =
                MessagingStart(reduced, {}) {
                    done.add(it.word)
                    if (it == StartStepName.SENDS) held.await()
                }
            launch { slow.run(StartReason.PROCESS) }
            runCurrent()

            launch { slow.run(StartReason.ROLE_REGAINED) }
            runCurrent()
            assertEquals(whole.take(6), done)

            held.complete(Unit)
            advanceUntilIdle()
            assertEquals(whole + whole, done)
        }

    @Test
    fun aStepThatFailsStopsNoOther() {
        StartStepName.entries.forEach {
            done.clear()
            failing = it

            run(StartReason.ROLE_REGAINED)

            assertEquals(whole, done)
        }
    }

    @Test
    fun anErrorIsNotSwallowedAndNamesItsStep() {
        failing = StartStepName.SENDS
        error = OutOfMemoryError("made up")

        assertThrows(OutOfMemoryError::class.java) { run() }

        assertEquals("sends", Step.of(errors.single()))
        assertEquals(whole.take(6), done)
    }

    @Test
    fun theReducedStateLeavesOutWhatNeedsADatabaseAndAStepThatEndedItTwice() {
        record.add(End(NOW - 1_000, 500, "E", "downloads", 7, 1))
        record.add(End(NOW - 500, 900, "E", "downloads", 7, 1))

        received()

        assertEquals(listOf("held", "reserve", "clock", "floor", "missed", "sends", "storage"), done)
    }
}
