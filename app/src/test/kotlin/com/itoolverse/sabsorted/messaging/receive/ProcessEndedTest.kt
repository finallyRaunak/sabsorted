package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The process ends before one step after the other: the delivering thread stops there for good, and a new start
 * looks at the same store and files.
 */
class ProcessEndedTest {
    @get:Rule
    val folder = TemporaryFolder()

    private data class After(
        val rows: Int,
        val held: Int,
        val isMarked: Boolean,
        val hasFloor: Boolean,
    )

    private fun endBefore(
        step: String,
        isRefused: Boolean,
    ): After {
        val files = folder.newFolder("$step-$isRefused")
        val store = FakeReceiveStore()
        store.refuses = isRefused
        val first = ReceivingHarness(files, store = store)
        val ended = CountDownLatch(1)
        first.onStep = {
            if (it == step) {
                ended.countDown()
                CountDownLatch(1).await()
            }
        }
        thread(isDaemon = true) { first.deliver(sms("hello")) }
        assertTrue(step, ended.await(2, TimeUnit.SECONDS))

        store.onCall = {}
        val next = ReceivingHarness(files, store = store)
        next.onStep = {}
        val rows = runCatching { store.android.number(MessageKind.SMS, 1, "_id") }.map { 1 }.getOrDefault(0)
        val held = next.held.list()
        val isSeen = rows == 1 && store.isSeen(store.smsRef(1))
        return After(rows, held.size, isSeen || held.any { it.isAlerted }, next.floor.now() != null)
    }

    @Test
    fun aSavedMessageIsNeverMarkedBeforeItsAlert() {
        // The floor is lowered before the save, for the very first message of all.
        assertEquals("lowerTo", After(0, 0, isMarked = false, hasFloor = false), endBefore("lowerTo", false))
        assertEquals("insert", After(0, 0, isMarked = false, hasFloor = true), endBefore("insert", false))
        assertEquals("state", After(1, 0, isMarked = false, hasFloor = true), endBefore("state", false))
        assertEquals("alerts", After(1, 0, isMarked = false, hasFloor = true), endBefore("alerts", false))
        assertEquals("post", After(1, 0, isMarked = false, hasFloor = true), endBefore("post", false))
        assertEquals("setSeen", After(1, 0, isMarked = false, hasFloor = true), endBefore("setSeen", false))
        assertEquals("sorted", After(1, 0, isMarked = true, hasFloor = true), endBefore("sorted", false))
    }

    @Test
    fun aRefusedMessageIsHeldFromTheMomentItIsWritten() {
        assertEquals("lowerTo", After(0, 0, isMarked = false, hasFloor = false), endBefore("lowerTo", true))
        assertEquals("hold", After(0, 0, isMarked = false, hasFloor = true), endBefore("hold", true))
        assertEquals("post", After(0, 1, isMarked = false, hasFloor = true), endBefore("post", true))
        assertEquals("markAlerted", After(0, 1, isMarked = false, hasFloor = true), endBefore("markAlerted", true))
        assertEquals("sorted", After(0, 1, isMarked = true, hasFloor = true), endBefore("sorted", true))
    }
}
