package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val LATER = NOW + 60_000

/**
 * The very first time as the SMS app, before any start has run: the process of the first message ends before one
 * step after the other, and the second message comes. The first must not come to lie before the floor.
 */
class FirstMessageEndTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun aFirstMessageNotAlertedIsNeverBeforeTheFloor() {
        val silenced = mutableListOf<String>()
        var step = 0
        while (endAt(step, isRefused = false, silenced)) step++
        step = 0
        while (endAt(step, isRefused = true, silenced)) step++

        assertEquals(emptyList<String>(), silenced)
    }

    /** False when the first delivery has fewer steps than that. */
    private fun endAt(
        step: Int,
        isRefused: Boolean,
        silenced: MutableList<String>,
    ): Boolean {
        val files = folder.newFolder("$step-$isRefused")
        val store = FakeReceiveStore()
        store.refuses = isRefused
        val first = ReceivingHarness(files, store = store)
        var taken = 0
        var name = ""
        val reached = CountDownLatch(1)
        val over = CountDownLatch(1)
        first.onStep = {
            if (taken++ == step) {
                name = it
                reached.countDown()
                over.countDown()
                CountDownLatch(1).await()
            }
        }
        thread(isDaemon = true) {
            first.deliver(sms("made up first"))
            over.countDown()
        }
        over.await(2, TimeUnit.SECONDS)
        if (reached.count > 0) return false

        store.onCall = {}
        store.refuses = false
        val next = ReceivingHarness(files, store = store)
        next.clock = LATER
        next.deliver(sms("made up second"))

        val ref = store.smsRef(1)
        val date = store.android.number(MessageKind.SMS, 1, "date")
        // The row of the first, where it was saved: the second's has the later date.
        val isOwed = date != null && date < LATER && !store.isSeen(ref)
        if (isOwed && date!! < next.floor.now()!!) silenced.add("$name, refused=$isRefused")
        return true
    }
}
