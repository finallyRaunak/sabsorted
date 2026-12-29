// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What changes in the store while the first import is not finished.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val COUNT = 30L

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

private fun sms(id: Long) = storedSms(id = id, body = "Made-up line number $id.", dateMs = MADE_UP_TIME + id * 1_000)

class UnfinishedImportTest {
    @get:Rule
    val world = SyncWorld(pageSize = 5)

    private fun fill() = (1..COUNT).forEach { world.store.add(sms(it)) }

    private suspend fun readOnePage() {
        var pages = 0
        assertEquals(ImportEnd.PAUSED, world.import.run { pages++ > 0 })
    }

    private suspend fun ids() = world.rows().map { it.providerId }.sorted()

    // One read in already and one not yet are removed, and a new one comes.
    private fun change() {
        world.store.remove(ref(COUNT))
        world.store.remove(ref(2))
        world.store.add(sms(COUNT + 1))
    }

    private val after = (1..COUNT + 1).filter { it != 2L && it != COUNT }

    @Test
    fun `an opening during an unfinished import takes in what changed, and leaves the rest to it`() =
        runBlocking<Unit> {
            fill()
            readOnePage()
            change()

            val result = world.startup.run()

            assertEquals(emptySet<StartStep>(), result.failed)
            assertTrue(result.isImportDue)
            assertEquals((COUNT - 4 until COUNT).toList() + (COUNT + 1), ids())
        }

    @Test
    fun `an import that finishes is followed by a pass, without another call`() =
        runBlocking<Unit> {
            fill()
            var isChanged = false
            val source =
                object : ImportSource {
                    override suspend fun firstImport() = world.import

                    override suspend fun sync() = world.sync
                }
            world.store.onCall = { method ->
                // Once a page is in, and before the next is read.
                if (method == "newestFirst" && !isChanged && world.sorted > 0) {
                    isChanged = true
                    change()
                }
            }

            assertEquals(ImportEnd.FINISHED, importAndKeepUp(source) { false })

            assertEquals(after, ids())
        }

    @Test
    fun `passes beside a running import neither double nor drop a row, and it goes on between them`() =
        runBlocking<Unit> {
            fill()
            readOnePage()
            val calls = mutableListOf<String>()
            world.store.onCall = { calls += it }
            change()

            val import = async { world.import.run() }
            val passes =
                async {
                    do {
                        assertEquals(PassEnd.CLEAN, world.pass.run())
                    } while (!import.isCompleted)
                }

            assertEquals(ImportEnd.FINISHED, import.await())
            passes.await()
            assertEquals(PassEnd.CLEAN, world.pass.run())
            assertEquals(after, ids())
            val firstPass = calls.indexOf("stubs")
            assertTrue("the import read pages while passes ran", calls.lastIndexOf("newestFirst") > firstPass)
        }
}
