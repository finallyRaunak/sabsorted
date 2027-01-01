package com.itoolverse.sabsorted.messaging.alert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// A pause that was to end early and did not takes [LONG] and so fails the limit of its test.
private const val LONG = 60_000L
private const val LIMIT = 3_000L
private const val SHORT = 120L

class WakingClockTest {
    private val clock = WakingClock { 42 }

    private fun timeOf(work: () -> Unit): Long {
        val before = System.nanoTime()
        work()
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before)
    }

    // On a thread of its own, as a pause of the test's would take its interrupt with it.
    private fun pausing(
        ms: Long,
        before: () -> Unit = {},
        after: () -> Unit = {},
    ): Pair<Thread, CountDownLatch> {
        val done = CountDownLatch(1)
        val pauser =
            thread(isDaemon = true) {
                before()
                clock.pause(ms)
                after()
                done.countDown()
            }
        return pauser to done
    }

    private fun CountDownLatch.isOver(ms: Long = LIMIT) = await(ms, TimeUnit.MILLISECONDS)

    private fun Thread.awaitAsleep() {
        while (state != Thread.State.TIMED_WAITING && state != Thread.State.TERMINATED) Thread.yield()
    }

    @Test
    fun theTimeIsWhatItIsGiven() = assertEquals(42L, clock.now())

    @Test
    fun aPauseTakesItsTime() = assertTrue(timeOf { clock.pause(SHORT) } >= SHORT - 1)

    @Test
    fun aWakeEndsThePauseUnderWay() {
        val (pauser, done) = pausing(LONG)
        pauser.awaitAsleep()

        clock.wake()

        assertTrue(done.isOver())
    }

    @Test
    fun aWakeWithNoPauseUnderWayEndsTheNextOneAndNoOther() {
        repeat(3) { clock.wake() }

        assertTrue(pausing(LONG).second.isOver())
        assertTrue("several count as one", timeOf { clock.pause(SHORT) } >= SHORT - 1)
    }

    @Test
    fun aWakeThatEndedAPauseEndsNoSecondOne() {
        val (pauser, done) = pausing(LONG)
        pauser.awaitAsleep()
        clock.wake()
        assertTrue(done.isOver())

        assertTrue(timeOf { clock.pause(SHORT) } >= SHORT - 1)
    }

    @Test
    fun aPauseOfNothingReturnsAtOnceAndLeavesAWakeForTheNext() {
        clock.wake()

        val (_, done) =
            pausing(LONG, before = {
                clock.pause(0)
                clock.pause(-5)
                clock.pause(Long.MIN_VALUE)
            })

        assertTrue(done.isOver())
    }

    @Test
    fun anInterruptEndsNoPauseAndIsKept() {
        var isKept = false
        var took = 0L
        var before = 0L
        val (pauser, done) =
            pausing(
                SHORT * 2,
                before = { before = System.nanoTime() },
                after = {
                    took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before)
                    isKept = Thread.currentThread().isInterrupted
                },
            )
        pauser.awaitAsleep()

        pauser.interrupt()

        assertTrue(done.isOver())
        assertTrue("the whole pause", took >= SHORT * 2 - 1)
        assertTrue(isKept)
    }

    @Test
    fun interruptAfterInterruptDoesNotStartThePauseAgain() {
        val (pauser, done) = pausing(SHORT * 2)
        val from = System.nanoTime()

        while (!done.isOver(SHORT / 6) && System.nanoTime() - from < TimeUnit.MILLISECONDS.toNanos(LIMIT)) {
            pauser.interrupt()
        }

        assertTrue(System.nanoTime() - from < TimeUnit.MILLISECONDS.toNanos(LIMIT))
    }

    @Test
    fun anInterruptFromBeforeEndsNoPauseEitherAndAWakeStillDoes() {
        var isKept = false
        val (pauser, done) =
            pausing(
                LONG,
                before = { Thread.currentThread().interrupt() },
                after = { isKept = Thread.currentThread().isInterrupted },
            )
        assertFalse(done.isOver(SHORT))
        pauser.awaitAsleep()

        clock.wake()

        assertTrue(done.isOver())
        assertTrue(isKept)
    }
}
