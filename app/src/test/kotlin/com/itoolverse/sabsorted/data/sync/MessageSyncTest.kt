// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val DAY = 86_400_000L

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

class MessageSyncTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun started() {
        world.import.run()
        world.phone.now = MADE_UP_TIME
    }

    @Test
    fun `a stored message gets its row, also before the import, and a gone one does nothing`() =
        runBlocking<Unit> {
            world.store.add(storedSms(id = 1))

            assertEquals(PassEnd.CLEAN, world.sync.onMessageStored(ref(1)))
            assertEquals(PassEnd.CLEAN, world.sync.onMessageStored(ref(2)))

            assertEquals(listOf(1L), world.rows().map { it.providerId })
        }

    @Test
    fun `a stored message brings an archived chat back`() =
        runBlocking<Unit> {
            val old = storedSms(id = 1, dateMs = MADE_UP_TIME - DAY)
            world.store.add(old)
            started()
            val note = world.addNote(old) { it.copy(archivedAt = MADE_UP_TIME - 1_000) }
            world.store.add(storedSms(id = 2, body = "Made-up second."))

            world.sync.onMessageStored(ref(2))

            assertEquals(null, world.noteById(note).archivedAt)
        }

    @Test
    fun `a chat that could not be brought back is tried again by the next pass`() =
        runBlocking<Unit> {
            // Archived before anything was imported, so that the store has to say which chat it is in.
            val old = storedSms(id = 1, dateMs = MADE_UP_TIME - DAY)
            world.store.add(old)
            val note = world.addNote(old) { it.copy(archivedAt = MADE_UP_TIME - 1_000) }
            world.store.add(storedSms(id = 2, body = "Made-up second."))
            world.catchUp.run()
            var reads = 0
            world.store.onCall = { if (it == "read" && ++reads == 2) world.store.failNext = 1 }
            world.sync.onMessageStored(ref(2))
            world.store.onCall = {}
            check(world.noteById(note).archivedAt != null) { "the made-up failure did not reach the archive mark" }

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(null, world.noteById(note).archivedAt)
        }

    @Test
    fun `calls made at once become one run and one more`() =
        runBlocking<Unit> {
            started()
            var walks = 0
            world.store.onCall = { if (it == "stubs") walks++ }
            world.sync.onStoreChanged()
            val perRun = walks
            walks = 0

            (1..5).map { async(start = CoroutineStart.UNDISPATCHED) { world.sync.onStoreChanged() } }.awaitAll()

            assertEquals(2 * perRun, walks)
        }

    @Test
    fun `opening the app looks at the contacts and a store change does not`() =
        runBlocking<Unit> {
            started()
            world.phone.contactReads = 0

            world.sync.onStoreChanged()
            assertEquals(0, world.phone.contactReads)
            world.sync.onAppOpened()
            assertEquals(1, world.phone.contactReads)
        }

    @Test
    fun `a message that arrives with a right clock puts rows dated ahead back to their arrival`() =
        runBlocking<Unit> {
            val ahead = storedSms(id = 1, dateMs = MADE_UP_TIME - 9 * DAY, dateSentMs = MADE_UP_TIME + 5 * DAY)
            world.store.add(ahead)
            started()
            assertEquals(MADE_UP_TIME + 5 * DAY, world.rowOf(ref(1)).listDateMs)
            world.store.add(storedSms(id = 2, dateMs = MADE_UP_TIME, dateSentMs = MADE_UP_TIME - 1_000))

            world.sync.onMessageStored(ref(2))

            assertEquals(MADE_UP_TIME - 9 * DAY, world.rowOf(ref(1)).listDateMs)
            assertEquals(MADE_UP_TIME, world.rowOf(ref(2)).listDateMs)
            world.write(ref(1))
            assertEquals("after another write", MADE_UP_TIME - 9 * DAY, world.rowOf(ref(1)).listDateMs)
        }

    @Test
    fun `a number newly written to makes its marked messages stale`() =
        runBlocking<Unit> {
            val scam = "Your KYC is pending. Your account will be blocked today, click http://pay.example now."
            world.store.add(storedSms(id = 1, body = scam))
            world.store.add(storedSms(id = 2, body = scam, address = "9000000002"))
            started()
            val marked = world.rowOf(ref(1))
            check(marked.scamFinding != null) { "the made-up text is not marked" }
            world.store.add(storedSms(id = 3, box = MessageBox.SENT, dateMs = MADE_UP_TIME))

            world.pass.run()

            assertEquals(0, world.rowOf(ref(1)).ruleVersion)
            assertEquals(marked.ruleVersion, world.rowOf(ref(2)).ruleVersion)
        }
}
