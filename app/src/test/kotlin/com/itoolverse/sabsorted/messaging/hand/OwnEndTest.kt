package com.itoolverse.sabsorted.messaging.hand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class OwnEndTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val inHand = InHand()
    private val record by lazy { EndRecordFile(folder.root) }
    private var ended = 0
    private val endedLatch = CountDownLatch(1)

    private fun ownEnd(
        into: EndRecordFile = record,
        waitMs: Long = LONG_MS,
    ) = OwnEnd(
        inHand = inHand,
        record = into,
        clock = { AT_MS },
        end = {
            ended++
            endedLatch.countDown()
        },
        appVersion = VERSION,
        elapsed = { ELAPSED_MS },
        waitMs = waitMs,
    )

    private fun OwnEnd.fail(error: Throwable = IllegalStateException()) =
        uncaughtException(Thread.currentThread(), error)

    private fun takenElsewhere(): Hand {
        lateinit var hand: Hand
        thread { hand = inHand.take() }.join()
        return hand
    }

    @Test
    fun theHandlerNeverCallsAnother() {
        var others = 0
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, _ -> others++ }

            ownEnd().fail()

            assertEquals(0, others)
            assertEquals(1, ended)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun whatHappenedIsNoted() {
        val error = runCatching { Step.running("sorting") { error("made up") } }.exceptionOrNull()!!

        ownEnd().fail(error)

        val end = record.ends().single()
        assertEquals(AT_MS, end.atMs)
        assertEquals(ELAPSED_MS, end.elapsedMs)
        assertEquals("java.lang.IllegalStateException", end.kind)
        assertEquals("sorting", end.step)
        assertEquals(VERSION, end.appVersion)
    }

    @Test
    fun itWaitsForAMessageInHand() {
        val hand = takenElsewhere()
        val failing = thread { ownEnd().fail() }

        assertFalse(endedLatch.await(SHORT_MS, TimeUnit.MILLISECONDS))
        hand.release()

        assertTrue(endedLatch.await(LONG_MS, TimeUnit.MILLISECONDS))
        failing.join()
    }

    @Test
    fun itWaitsTwoSecondsAtMost() {
        assertEquals(2_000L, OwnEnd.WAIT_MS)
        takenElsewhere()

        ownEnd(waitMs = SHORT_MS).fail()

        assertEquals(1, ended)
    }

    @Test
    fun anErrorOfTheReceivingThreadItselfDoesNotWaitForItsOwnHand() {
        inHand.take()
        val started = System.nanoTime()

        ownEnd().fail()

        assertEquals(1, ended)
        assertTrue(System.nanoTime() - started < TimeUnit.MILLISECONDS.toNanos(LONG_MS))
    }

    @Test
    fun aSecondErrorWhileEndingChangesNothing() {
        val hand = takenElsewhere()
        val handler = ownEnd()
        val first = thread { handler.fail() }
        while (first.state != Thread.State.TIMED_WAITING) Thread.yield()

        handler.fail(OutOfMemoryError())
        assertEquals(0, ended)
        assertTrue(record.ends().isEmpty())
        hand.release()
        first.join()

        assertEquals(1, ended)
        assertEquals("java.lang.IllegalStateException", record.ends().single().kind)
    }

    @Test
    fun aRecordThatCannotBeWrittenStillEndsTheProcess() {
        val notAFolder = folder.newFile("taken")

        ownEnd(into = EndRecordFile(notAFolder)).fail()

        assertEquals(1, ended)
    }

    @Test
    fun onlyTheClassNameOfTheErrorIsKept() {
        val cause = IllegalArgumentException("$MARKER cause")

        ownEnd().fail(IllegalStateException(MARKER, cause))

        val written =
            folder.root
                .walk()
                .filter(File::isFile)
                .joinToString { it.readText() }
        assertTrue(written.contains("java.lang.IllegalStateException"))
        assertFalse(written.contains(MARKER))
    }

    private companion object {
        const val MARKER = "made-up-marker"
        const val AT_MS = 1_000_000L
        const val ELAPSED_MS = 5_000L
        const val VERSION = 3L
        const val SHORT_MS = 50L
        const val LONG_MS = 4_000L
    }
}
