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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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
private val NOTICE = MessageRef(MessageKind.MMS, 4)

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
        MessagingStart(reduced, { done.add("sort") }, { fetched(it) }) {
            done.add(it.word)
            if (it == failing) {
                errors.add(error)
                throw error
            }
        }
    }

    private fun fetched(ref: MessageRef) {
        done.add("fetch")
        assertEquals(NOTICE, ref)
        if (isFetchFailing) throw error.also { errors.add(it) }
    }

    private var isFetchFailing = false

    private fun run(reason: StartReason = StartReason.PROCESS) = runBlocking { start.run(reason) }

    private fun received(ref: MessageRef? = REF) = runBlocking { start.received(ref) }

    private val whole = StartStepName.entries.filter { it != StartStepName.APP_OPENED }.map { it.word }
    private val opening =
        listOf("held", "reserve", "clock", "floor", "missed", "app-opened", "after-sorting")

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
                "removals",
                "restore",
                "backups",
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

        // Also for a delivery report, which has no ref either: no download pass for it.
        assertEquals(listOf("held", "clock", "storage"), done)
    }

    @Test
    fun aNoticeThatTheHeldTrySavesIsFetchedByWhatFollowsItsRow() =
        runTest {
            val reduced = ReducedState(record, { NOW }, 7, { 1 }, { 1_000 })
            var saves = false
            lateinit var trying: MessagingStart
            trying =
                MessagingStart(reduced, {}, { fetched(it) }) {
                    done.add(it.word)
                    // As the try passes the row it made on, to run by itself.
                    if (saves && it == StartStepName.HELD) launch { trying.received(NOTICE) }
                }
            trying.run(StartReason.PROCESS)
            done.clear()
            saves = true

            trying.received(null)
            advanceUntilIdle()

            assertEquals(listOf("held", "clock", "storage", "fetch", "clock", "storage"), done)
        }

    @Test
    fun aPictureNoticeThatArrivesInARunningProcessIsFetchedAfterItsSorting() {
        run()
        done.clear()

        received(NOTICE)

        assertEquals(listOf("sort", "fetch", "clock", "storage"), done)
    }

    @Test
    fun theNoticeTheProcessStartedForIsFetchedByTheDownloadStepAlone() {
        received(NOTICE)

        assertEquals(whole.take(5) + "sort" + whole.drop(5), done)
    }

    @Test
    fun aNoticeTheProcessStartedForIsStillFetchedWhereTheDownloadStepIsLeftOut() {
        record.add(End(NOW - 1_000, 500, "E", "downloads", 7, 1))
        record.add(End(NOW - 500, 900, "E", "downloads", 7, 1))

        received(NOTICE)

        assertEquals(listOf("held", "reserve", "clock", "floor", "missed", "sends", "storage", "fetch"), done)
    }

    @Test
    fun aNoticeIsFetchedInTheReducedStateToo() {
        record.add(End(NOW - 1_000, 500, "E", "sends", 7, 1))
        record.add(End(NOW - 500, 900, "E", "sends", 7, 1))
        run()
        done.clear()

        received(NOTICE)

        assertEquals(listOf("fetch", "clock", "storage"), done)
    }

    @Test
    fun aFetchThatEndedTheProcessTwiceIsLeftOut() {
        record.add(End(NOW - 1_000, 500, "E", "fetch", 7, 1))
        record.add(End(NOW - 500, 900, "E", "fetch", 7, 1))
        run()
        done.clear()

        received(NOTICE)

        assertEquals(listOf("clock", "storage"), done)
    }

    @Test
    fun aFetchThatFailsStopsNothingAndAnErrorNamesIt() {
        run()
        done.clear()
        isFetchFailing = true

        received(NOTICE)

        assertEquals(listOf("sort", "fetch", "clock", "storage"), done)
        error = OutOfMemoryError("made up")

        assertThrows(OutOfMemoryError::class.java) { received(NOTICE) }

        assertEquals("fetch", Step.of(errors.last()))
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
                MessagingStart(reduced, {}, {}) {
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

    @Test
    fun anOpeningRunsItsStepsEachTime() {
        // An opening that starts the process: the data layer's start has done what an opening does.
        run(StartReason.APP_OPENED)
        assertEquals(whole, done)
        done.clear()

        run(StartReason.APP_OPENED)
        run(StartReason.APP_OPENED)

        assertEquals(opening + opening, done)
    }

    @Test
    fun openingsWhileAStartRunsFollowItOnce() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val reduced = ReducedState(record, { NOW }, 7, { 1 }, { 1_000 })
            val slow =
                MessagingStart(reduced, {}, {}) {
                    done.add(it.word)
                    if (it == StartStepName.SENDS) gate.await()
                }
            launch { slow.run(StartReason.PROCESS) }
            runCurrent()

            repeat(3) { launch { slow.run(StartReason.APP_OPENED) } }
            runCurrent()
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(whole + opening, done)
        }

    private var isWhole = false

    private fun TestScope.owing() =
        MessagingStart(
            ReducedState(record, { NOW }, 7, { 1 }, { 1_000 }),
            { done.add("sort") },
            {},
            { isWhole },
            backgroundScope,
        ) { done.add(it.word) }

    @Test
    fun aCheckThatIsNotWholeComesAgainOnceByItself() =
        runTest {
            val owing = owing()
            owing.run(StartReason.PROCESS)
            done.clear()

            advanceTimeBy(29_000)
            assertEquals(emptyList<String>(), done)
            advanceTimeBy(2_000)
            assertEquals(listOf("floor", "missed"), done)
            done.clear()
            advanceTimeBy(300_000)

            assertEquals(emptyList<String>(), done)
        }

    @Test
    fun aCheckThatIsNotWholeComesAgainAtTheNextMessageUntilItIs() =
        runTest {
            val owing = owing()
            owing.run(StartReason.PROCESS)
            done.clear()

            owing.received(REF)
            assertEquals(listOf("floor", "missed", "sort", "clock", "storage"), done)
            isWhole = true
            owing.received(REF)
            done.clear()
            owing.received(REF)
            advanceTimeBy(60_000)

            assertEquals(listOf("sort", "clock", "storage"), done)
        }

    @Test
    fun whoWaitsForTheAlertsIsToldAfterThem() {
        runBlocking { start.run(StartReason.PROCESS) { done.add("told") } }
        assertEquals("told", done[whole.indexOf("missed") + 1])
        done.clear()

        runBlocking { start.run(StartReason.PROCESS) { done.add("told") } }

        assertEquals(listOf("told"), done)
    }

    // A screen that closes before its turn comes must not stop every later opening.
    @Test
    fun anOpeningCancelledWhileItWaitsLeavesLaterOnesToRun() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            var holds = false
            val reduced = ReducedState(record, { NOW }, 7, { 1 }, { 1_000 })
            val gated =
                MessagingStart(reduced, {}, {}) {
                    done.add(it.word)
                    if (holds && it == StartStepName.HELD) gate.await()
                }
            gated.run(StartReason.PROCESS)
            holds = true
            val running = launch { gated.run(StartReason.ROLE_REGAINED) }
            runCurrent()
            val waiting = launch { gated.run(StartReason.APP_OPENED) }
            runCurrent()

            waiting.cancel()
            gate.complete(Unit)
            running.join()
            done.clear()
            gated.run(StartReason.APP_OPENED)

            assertEquals(opening, done)
        }
}
