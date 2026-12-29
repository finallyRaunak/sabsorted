// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.copy
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.parser.MessageSorter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import kotlin.concurrent.thread

private const val DEADLINE_MS = 5_000L
private const val WAIT_MS = 200L

class FirstImportTest {
    @get:Rule
    val world = SyncWorld(pageSize = 3)

    private fun message(id: Long) = storedSms(id = id, body = "Made-up line $id.", dateMs = 1_000L * (id + 100))

    private fun changed(id: Long) = storedSms(id = id, body = "Changed.", dateMs = 1_000L * (id + 100))

    private fun fill(count: Long) = (1L..count).forEach { world.store.add(message(it)) }

    private suspend fun ids() = world.rows().map { it.providerId }.sorted()

    @Test
    fun `everything is read newest first, a page at a time, and remembered as done`() =
        runBlocking<Unit> {
            fill(8)
            assertEquals(ImportProgress.NotStarted, world.import.progress.first())

            assertEquals(ImportEnd.FINISHED, world.import.run())

            assertEquals((8L downTo 1L).toList(), world.rows().map { it.providerId })
            assertEquals(3, world.store.maxPageAsked)
            assertEquals("8", world.derived.dao().state(SyncKey.HIGHEST_SMS_ID))
            assertEquals("8", world.derived.dao().state(SyncKey.IMPORT_TOTAL))
            assertNotNull(world.derived.dao().state(SyncKey.IMPORT_FINISHED))
            assertNotNull(
                world.user
                    .dao()
                    .info()
                    ?.importedAt,
            )
            assertEquals(ImportProgress.Finished, world.import.progress.first())
        }

    @Test
    fun `a message with an id below 1 is read like any other`() =
        runBlocking<Unit> {
            listOf(-4L, 0L, 1L, 2L).forEach { world.store.add(message(it)) }

            world.import.run()

            assertEquals(listOf(-4L, 0L, 1L, 2L), ids())
        }

    @Test
    fun `an empty store is imported`() =
        runBlocking<Unit> {
            assertEquals(ImportEnd.FINISHED, world.import.run())
        }

    @Test
    fun `a run asked to stop goes on from its place`() =
        runBlocking<Unit> {
            fill(8)
            var pages = 0

            assertEquals(ImportEnd.PAUSED, world.import.run { pages++ == 1 })
            assertEquals(listOf(6L, 7L, 8L), ids())
            assertEquals(ImportProgress.Paused(3, 8), world.import.progress.first())
            assertNull(world.derived.dao().state(SyncKey.IMPORT_FINISHED))

            var reads = 0
            world.store.onCall = { if (it == "newestFirst") reads++ }
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals((1L..8L).toList(), ids())
            assertEquals("the page read before is not read again", 2, reads)
        }

    @Test
    fun `a failed or refused read is not the end and moves nothing`() =
        runBlocking<Unit> {
            fill(8)
            var reads = 0
            world.store.onCall = { if (it == "newestFirst" && ++reads == 2) world.store.failNext = 1 }
            assertEquals(ImportEnd.FAILED, world.import.run())
            val position = world.derived.dao().state(SyncKey.IMPORT_POSITION)

            world.store.onCall = {}
            world.store.ready = false
            assertEquals(ImportEnd.NO_ACCESS, world.import.run())
            assertEquals(position, world.derived.dao().state(SyncKey.IMPORT_POSITION))
            assertNull(world.derived.dao().state(SyncKey.IMPORT_FINISHED))

            world.store.ready = true
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals((1L..8L).toList(), ids())
        }

    @Test
    fun `a cancelled run stops and a later one finishes`() =
        runBlocking<Unit> {
            fill(8)
            val inside = CompletableDeferred<Unit>()
            val go = CompletableDeferred<Unit>()
            world.beforeSort = {
                if (world.sorted == 4) {
                    inside.complete(Unit)
                    go.await()
                }
            }
            coroutineScope {
                val run = launch(Dispatchers.Default) { world.import.run() }
                inside.await()
                run.cancel()
                go.complete(Unit)
                run.join()
                assertTrue(run.isCancelled)
            }
            assertNull(world.derived.dao().state(SyncKey.IMPORT_FINISHED))

            world.beforeSort = {}
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals((1L..8L).toList(), ids())
        }

    @Test
    fun `a user db that was not told of the finished import is told at the next run`() =
        runBlocking<Unit> {
            fill(2)
            world.import.run()
            val info = checkNotNull(world.user.dao().info())
            world.user.dao().putInfo(info.copy(importedAt = null))

            assertEquals(ImportEnd.FINISHED, world.import.run())

            assertNotNull(
                world.user
                    .dao()
                    .info()
                    ?.importedAt,
            )
        }

    @Test
    fun `messages added, changed and removed by another app between pages leave the rest each once`() =
        runBlocking<Unit> {
            fill(12)
            var reads = 0
            world.store.onCall = { method ->
                if (method == "newestFirst") {
                    when (++reads) {
                        2 -> {
                            world.store.add(message(13))
                            world.store.remove(MessageRef(MessageKind.SMS, 11))
                            world.store.remove(MessageRef(MessageKind.SMS, 5))
                        }

                        3 -> {
                            // 12 has been read; 2 has not.
                            listOf(12L, 2L).forEach {
                                world.store.replace(MessageRef(MessageKind.SMS, it), changed(it))
                            }
                        }
                    }
                }
            }

            assertEquals(ImportEnd.FINISHED, world.import.run())

            // 11 was read before it went, 13 is above the highest id noted and is for the later pass.
            val expected = (1L..12L) - 5L
            assertEquals(expected, ids())
            assertEquals("12", world.derived.dao().state(SyncKey.HIGHEST_SMS_ID))
            val prints = world.rows().associate { it.providerId to it.exactPrint }
            assertEquals(world.exactOf(changed(2)), prints[2L])
            // Read before it changed: the later pass finds that.
            assertEquals(world.exactOf(message(12)), prints[12L])
        }

    @Test
    fun `equal messages and equal dates on both sides of a page border are each read once`() =
        runBlocking<Unit> {
            // Pages of 3: 8, 7, 6 | 5, 4, 3 | 2, 1. Ids 6 and 5 are equal; 3 and 2 only share their date.
            val twin = storedSms(id = 6, body = "Twice.", dateMs = 500_000)
            mapOf(8L to 900_000L, 7L to 800_000L, 4L to 300_000L, 1L to 50_000L).forEach { (id, date) ->
                world.store.add(storedSms(id = id, body = "Made-up line $id.", dateMs = date))
            }
            world.store.add(twin)
            world.store.add(twin.copy(ref = sms(5)))
            world.store.add(storedSms(id = 3, body = "One.", dateMs = 100_500))
            world.store.add(storedSms(id = 2, body = "Other.", dateMs = 100_500))
            val id = world.addNote(twin, providerId = null) { it.copy(binAt = 1, identicalCount = 2) }

            assertEquals(ImportEnd.FINISHED, world.import.run())

            assertEquals((1L..8L).toList(), ids())
            val binned = world.rows().filter { it.placement == MessagePlace.BIN }.map { it.providerId }
            assertEquals(listOf(checkNotNull(world.noteById(id).providerId)), binned)
        }

    @Test
    fun `a new message is written while the import is inside a page`() =
        runBlocking<Unit> {
            fill(8)
            val inside = CompletableDeferred<Unit>()
            val go = CompletableDeferred<Unit>()
            world.beforeSort = {
                if (it.body == "Made-up line 4.") {
                    inside.complete(Unit)
                    go.await()
                }
            }
            coroutineScope {
                val run = async(Dispatchers.Default) { world.import.run() }
                inside.await()
                val new = message(20)
                withTimeout(DEADLINE_MS) { world.arrive(new) }
                assertNotNull(world.rowOf(new.ref))
                assertTrue(!run.isCompleted)
                go.complete(Unit)
                assertEquals(ImportEnd.FINISHED, run.await())
            }
            assertEquals((1L..8L) + 20L, ids())
        }

    // No receiver is built yet: what one does first is to save and to check, then to write the row.
    @Test
    fun `saving and checking a message finish while both databases and the lock are held, its row waits`() =
        runBlocking<Unit> {
            val held = CompletableDeferred<Unit>()
            val go = CompletableDeferred<Unit>()
            coroutineScope {
                val holder =
                    launch(Dispatchers.Default) {
                        world.lock.withLock {
                            world.user.withWriteTransaction {
                                world.derived.withWriteTransaction {
                                    held.complete(Unit)
                                    go.await()
                                }
                            }
                        }
                    }
                held.await()
                var saved = 0L
                var protected = false
                val received =
                    thread {
                        val sms = NewSms(null, "482915 is your OTP.", 1, null, null)
                        saved = world.store.insertIncoming(sms)
                        val check = MessageSorter().quickCheck(null, sms.body, Instant.EPOCH, world.phone.zone())
                        protected = check.codes.isProtected
                    }
                received.join(DEADLINE_MS)
                assertTrue("still waiting", !received.isAlive)
                assertTrue(saved > 0 && protected)
                val row =
                    async(Dispatchers.Default) {
                        world.writer.write(world.stored(sms(saved)), Origin.NEW)
                    }
                assertNull(withTimeoutOrNull(WAIT_MS) { row.join() })
                go.complete(Unit)
                assertEquals(WriteResult.WRITTEN, row.await())
                holder.join()
            }
        }

    private fun sms(id: Long) = MessageRef(MessageKind.SMS, id)
}
