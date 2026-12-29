// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

private const val DEADLINE_MS = 5_000L

class FirstImportTest {
    @get:Rule
    val world = SyncWorld(pageSize = 3)

    private fun message(id: Long) = storedSms(id = id, body = "Made-up line $id.", dateMs = 1_000L * (id + 100))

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
                            world.store.replace(MessageRef(MessageKind.SMS, 12), message(12))
                            world.store.replace(MessageRef(MessageKind.SMS, 2), message(2))
                        }
                    }
                }
            }

            assertEquals(ImportEnd.FINISHED, world.import.run())

            // 11 was read before it went, 13 is above the highest id noted and is for the later pass.
            val expected = (1L..12L) - 5L
            assertEquals(expected, ids())
            assertEquals("12", world.derived.dao().state(SyncKey.HIGHEST_SMS_ID))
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

    @Test
    fun `saving and checking a message wait for neither database nor the lock`() =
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
                withTimeout(DEADLINE_MS) {
                    async(Dispatchers.IO) {
                        val sms = NewSms(null, "482915 is your OTP.", 1, null, null)
                        assertTrue(world.store.insertIncoming(sms) > 0)
                        val check = MessageSorter().quickCheck(null, sms.body, Instant.EPOCH, world.phone.zone())
                        assertTrue(check.codes.isProtected)
                    }.await()
                }
                go.complete(Unit)
                holder.join()
            }
        }
}
