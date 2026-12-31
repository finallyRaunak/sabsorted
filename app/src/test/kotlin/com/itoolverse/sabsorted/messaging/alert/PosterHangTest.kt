package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val WAIT_MS = 500L

/** One effect of the worker never returns. What arrives next still reaches Android, up to the places kept free. */
class PosterHangTest {
    private val rig = AlertRig(25)
    private val hanging = CountDownLatch(1)
    private val release = CountDownLatch(1)
    private val threads = mutableListOf<Thread>()

    @After
    fun release() {
        release.countDown()
        threads.forEach { it.join() }
    }

    private fun hang() {
        hanging.countDown()
        release.await(5, TimeUnit.SECONDS)
    }

    /** With the room full, one more arrives and the worker stops at the effect [arm] sets up. */
    private fun check(arm: () -> Unit) {
        rig.post(*(1L..rig.room.toLong()).map { alert(it, received = it) }.toTypedArray())
        arm()
        val trigger = alert(50, received = 50)
        rig.poster.post(trigger, rig.done(trigger.key))
        threads.add(thread { rig.executor.runAll() })
        assertTrue("the effect was not reached", hanging.await(2, TimeUnit.SECONDS))

        val later = (51L..53).map { alert(it, received = it) } + code(54, received = 54)
        val caller = thread { later.forEach { rig.poster.post(it, rig.done(it.key)) } }.also(threads::add)
        caller.join(WAIT_MS)

        assertFalse("a post waited", caller.isAlive)
        assertTrue("dropped by Android", later.all { rig.android.holds(it.key.tag) })
    }

    @Test
    fun aNote() = check { rig.marks.onSet = { _, _ -> hang() } }

    @Test
    fun aWriteOfTheFile() = check { rig.file.onWrite = ::hang }

    @Test
    fun aCancel() = check { rig.android.onCancel = { hang() } }

    // Also for the callers: a post asks for no list.
    @Test
    fun aLookAtTheList() = check { rig.android.onList = ::hang }
}
