package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

private const val LIMIT = 10
private const val SLOW_MS = 2_000L
private const val LATE_MS = 3_000L
private const val TIMEOUT_MS = 4_000L
private const val SEVERAL = 30
private const val MANY = 80
private const val CHAT = "-1"

/** What the worker leaves alone while a caller is at it, and the small steps that keep it going. */
class PosterGuardTest {
    private val rig = AlertRig(LIMIT)
    private val first = alert(1)

    /** Ends a run of the worker where a test has seen enough. */
    private class Enough : Error()

    /**
     * Runs the worker and, once it has paused [after] times, holds a caller's post of [alert] just short of
     * Android while the worker goes on for [pauses] more. [look] then sees what the worker did meanwhile.
     */
    private fun whilePosting(
        alert: NewAlert,
        after: Int = 0,
        pauses: Int = SEVERAL,
        look: () -> Unit,
    ) {
        val isThere = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val done = rig.done(alert.key)
        val caller = thread(start = false, isDaemon = true) { rig.poster.post(alert, done) }
        rig.android.beforePost = {
            if (Thread.currentThread() == caller) {
                isThere.countDown()
                goOn.await()
            }
        }
        var paused = 0
        var isLooked = false
        val seeAndGoOn = {
            isLooked = true
            look()
            goOn.countDown()
            caller.join()
        }
        val enter = {
            caller.start()
            isThere.await()
        }
        if (after == 0) enter()
        rig.clock.onPause = {
            paused++
            if (paused == after) enter()
            if (paused == after + pauses) seeAndGoOn()
        }
        rig.executor.runAll()
        if (!isLooked) seeAndGoOn()
    }

    private fun posts(tag: String) = rig.android.posts.count { it.tag == tag }

    private fun cancelled(alert: NewAlert) = alert.key.tag in rig.android.cancels

    @Test
    fun oneACallerIsPostingIsNotTakenForListed() {
        rig.poster.post(first, rig.done(first.key))

        var isNoted = true

        whilePosting(first) { isNoted = rig.isSeen(first) }

        assertFalse(isNoted)
    }

    @Test
    fun oneACallerIsPostingIsNotPostedByTheWorker() {
        rig.android.drops = { it == first.key.tag }
        rig.poster.post(first, rig.done(first.key))
        var inHand = 0

        // Missed once, and by the end long enough to be posted again.
        whilePosting(first, after = 1) { inHand = posts(first.key.tag) }

        assertEquals(1, inHand)
    }

    // Without the guard the worker goes round for ever, without a pause.
    @Test(timeout = TIMEOUT_MS)
    fun oneACallerIsPostingDoesNotGiveWay() {
        val alerts = rig.ordinary(1L until rig.room)
        rig.post(*alerts.toTypedArray())
        rig.poster.post(alert(20, received = 20), rig.done(alert(20).key))

        var isKept = false

        whilePosting(alerts.first()) { isKept = rig.isSeen(alerts.first()) && !cancelled(alerts.first()) }

        assertTrue(isKept)
    }

    @Test
    fun oneThatIsLeavingIsNotCancelledWhileACallerPostsIt() {
        rig.android.delay = { if (it == SUMMARY_TAG) SLOW_MS else 0 }
        val alerts = rig.ordinary(1L until rig.room)
        rig.post(*alerts.toTypedArray())
        rig.poster.post(alert(20, received = 20), rig.done(alert(20).key))
        var isCancelled = true

        // It has begun to leave, and waits for the summary that counts it.
        whilePosting(alerts.first(), after = 1, pauses = MANY) { isCancelled = cancelled(alerts.first()) }

        assertFalse(isCancelled)
    }

    @Test
    fun oneRemovedAsTheWorkerPostsItAgainIsCancelled() {
        var isShed = true
        rig.android.drops = { isShed && it == first.key.tag }
        rig.poster.post(first, rig.done(first.key))
        rig.android.beforePost = {
            isShed = false
            rig.android.beforePost = {}
            rig.poster.remove(first.key)
        }

        rig.executor.runAll()

        assertFalse(rig.isShown(first))
    }

    @Test
    fun aPostWhileTheWorkerWaitsEndsTheWait() {
        rig.android.drops = { it == first.key.tag }
        rig.poster.post(first, rig.done(first.key))
        val times = mutableListOf<Long>()
        rig.clock.onPause = {
            times.add(rig.clock.now())
            if (times.size == 1) rig.poster.post(alert(2), rig.done(alert(2).key))
            if (times.size == 2) throw Enough()
        }

        runCatching { rig.executor.runAll() }

        assertEquals(times[0], times[1])
    }

    @Test
    fun theWorkerIsNotLetGoWithSomethingLeftForIt() {
        val board = Board(LIMIT)
        assertTrue(board.claim())
        board.add(Command.Removed(first.key.tag))

        assertFalse(board.release())
    }

    private fun chat(id: Long) = alert(id, received = id, chat = CHAT)

    private fun emptyHeader() {
        rig.post(chat(1), chat(2))
        rig.poster.remove(chat(1).key)
        rig.poster.remove(chat(2).key)
    }

    @Test
    fun oneThatAHeaderTookAlongComesBackWithoutASecondSound() {
        emptyHeader()
        var isDone = false
        rig.android.onCancel = {
            if (!isDone && it.startsWith(HEADER_PREFIX)) {
                isDone = true
                rig.poster.post(chat(3), rig.done(chat(3).key))
            }
        }

        rig.executor.runAll()

        assertTrue(isDone)
        assertTrue(rig.isShown(chat(3)))
        assertEquals(1, rig.android.sounds.count { it == chat(3).key.tag })
    }

    @Test
    fun aHeaderStaysWhileAChildIsOnItsWay() {
        emptyHeader()
        var headers = -1

        whilePosting(chat(3)) { headers = rig.android.cancels.count { it.startsWith(HEADER_PREFIX) } }

        assertEquals(0, headers)
    }

    @Test
    fun oneGivenUpWithNoSummaryAndListedLateIsNoted() {
        rig.android.off.add("summary")
        rig.android.delay = { LATE_MS }

        rig.post(first)

        assertTrue(rig.isShown(first))
        assertTrue(rig.isSeen(first))
    }
}
