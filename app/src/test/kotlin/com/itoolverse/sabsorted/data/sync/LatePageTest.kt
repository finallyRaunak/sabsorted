// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a page is when the lock comes to it later than it was read, and an import that is cancelled.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.ImportProgress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val AT = 1_767_225_600_000L
private const val SETTLE_MS = 300L
private const val LATCH_SECONDS = 5L

class LatePageTest {
    @get:Rule
    val world = SyncWorld(pageSize = 1)

    private val first = MessageRef(MessageKind.SMS, 1)

    @Test
    fun `a note written while the page waited for the lock is matched without a query under it`() =
        runBlocking<Unit> {
            val message = storedSms(dateMs = AT)
            world.store.add(message)
            world.addNote(storedSms(dateMs = AT + 200), providerId = null) { it.copy(decidedAt = null) }
            val asked = CompletableDeferred<Unit>()
            var locked = 0
            var waiting = true
            world.store.onCall = {
                if (it == "readAt") asked.complete(Unit)
                if (!waiting && world.lock.isHeld) locked++
            }

            val result =
                world.lock.withLock {
                    val write = async(Dispatchers.Default) { world.writer.write(listOf(message), Origin.IMPORT) }
                    asked.await()
                    delay(SETTLE_MS)
                    world.addNote(storedSms(dateMs = AT + 300), providerId = null) { it.copy(starredAt = 1) }
                    waiting = false
                    write
                }

            assertEquals(WriteResult.WRITTEN, result.await())
            assertEquals(0, locked)
            assertNotNull(world.noteAt(first)?.starredAt)
        }

    @Test
    fun `a page read before a message left the outbox does not put it back`() =
        runBlocking<Unit> {
            val sending = storedSms(box = MessageBox.OUTBOX)
            world.arrive(sending)
            world.store.replace(first, storedSms(box = MessageBox.SENT))
            world.write(first)

            world.writer.write(listOf(sending), Origin.IMPORT)

            assertEquals(MessageBox.SENT, world.rowOf(first).box)
        }

    @Test
    fun `an import cancelled while a new message reads the senders does not stay running`() =
        runBlocking<Unit> {
            (1L..2L).forEach { world.store.add(storedSms(id = it, dateMs = 1_000 + it)) }
            val reading = CountDownLatch(1)
            val goOn = CountDownLatch(1)
            var arrival: Job? = null
            var pages = 0
            lateinit var import: Job
            val stop = {
                val second = ++pages == 2
                if (second) {
                    runBlocking { world.derived.dao().markStale(emptyList()) }
                    world.store.onCall = {
                        if (it == "writtenTo") {
                            reading.countDown()
                            goOn.await(LATCH_SECONDS, TimeUnit.SECONDS)
                        }
                    }
                    arrival = launch(Dispatchers.Default) { world.arrive(storedSms(id = 3)) }
                    assertTrue(reading.await(LATCH_SECONDS, TimeUnit.SECONDS))
                    import.cancel()
                }
                second
            }
            import = launch(Dispatchers.Default) { world.import.run(stop) }
            assertTrue(reading.await(LATCH_SECONDS, TimeUnit.SECONDS))
            delay(SETTLE_MS)
            goOn.countDown()
            import.join()
            arrival?.join()

            assertTrue(world.import.progress.first() !is ImportProgress.Running)
        }
}
