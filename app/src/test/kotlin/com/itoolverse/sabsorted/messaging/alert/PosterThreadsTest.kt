package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.messaging.fake.dismissed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val WAIT_MS = 1_000L

/** One effect of the background work hangs, and posts go on reaching Android. */
class PosterThreadsTest {
    private val rig = AlertRig(10)
    private val hanging = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private val threads = mutableListOf<Thread>()

    @After
    fun release() {
        release.countDown()
        threads.forEach { it.join() }
    }

    /** Hangs the first time, until the test is over. */
    private fun hang() {
        if (hanging.count == 0L) return
        hanging.countDown()
        release.await(5, TimeUnit.SECONDS)
    }

    private fun startWorker() {
        threads.add(thread { rig.executor.runAll() })
        assertTrue("the effect was not reached", hanging.await(2, TimeUnit.SECONDS))
    }

    private fun returnsAtOnce(call: () -> Unit) {
        val caller = thread { call() }.also(threads::add)
        caller.join(WAIT_MS)
        assertFalse("the call waited", caller.isAlive)
    }

    private fun postsReachAndroid() {
        val before = rig.android.posts.size
        val later = listOf(code(21), alert(22), code(23))
        returnsAtOnce { later.forEach { rig.poster.post(it, rig.done(it.key)) } }
        assertTrue(
            later.all { next ->
                rig.android.posts
                    .drop(before)
                    .any { it.tag == next.key.tag }
            },
        )
    }

    @Test
    fun whileAMarkHangs() {
        rig.marks.onSet = { _, _ -> hang() }
        alert(1).let { rig.poster.post(it, rig.done(it.key)) }
        startWorker()

        postsReachAndroid()
    }

    @Test
    fun whileTheFileHangs() {
        rig.file.onWrite = ::hang
        (1L..9).map { alert(it) }.forEach { rig.poster.post(it, rig.done(it.key)) }
        startWorker()

        postsReachAndroid()
    }

    @Test
    fun whileTheListHangs() {
        rig.post(alert(1))
        rig.android.onList = { if (Thread.currentThread() === threads.firstOrNull()) hang() }
        alert(2).let { rig.poster.post(it, rig.done(it.key)) }
        startWorker()

        postsReachAndroid()
        returnsAtOnce { rig.poster.update(alert(1)) }
        returnsAtOnce { rig.poster.problem(AlertKey.Problem(ProblemKind.UNSENT, 1), null) }
        returnsAtOnce { rig.poster.isShowing(alert(1).key) }
        returnsAtOnce { rig.poster.remove(alert(1).key) }
        returnsAtOnce { rig.poster.dismissed(alert(2).key.tag) }
    }

    @Test
    fun aNewPostOfTheSameAlertIsNeitherCancelledNorMarkedUnseenAfterwards() {
        val alerts = (1L..9).map { alert(it) }
        rig.post(*alerts.take(7).toTypedArray())
        val first = alerts.first()
        var posted = false
        // Between the note that it is not seen and its removal, a code is found in it.
        rig.marks.onSet = { tag, seen ->
            if (tag == first.key.tag && !seen && !posted) {
                posted = true
                rig.poster.post(code(1), rig.done(first.key))
            }
        }

        rig.post(*alerts.drop(7).toTypedArray())

        assertTrue(posted)
        assertTrue(rig.android.cancels.none { it == first.key.tag })
        assertTrue(rig.isShown(first))
        assertTrue(rig.isSeen(first))
        assertEquals(2, rig.ends.getValue(first.key.tag).size)
    }
}
