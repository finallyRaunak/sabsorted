// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Every picture message is compared with its row by its parties once in a process, at the start of the app.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

private const val DAY = 86_400_000L

private fun picture(
    id: Long,
    sender: Int = 1,
) = storedMms(
    id = id,
    parties = listOf(Party(PartyRole.FROM, phoneSender(sender))),
    dateMs = MADE_UP_TIME + id,
    threadId = 1,
)

private fun ref(id: Long) = MessageRef(MessageKind.MMS, id)

class PictureCheckTest {
    @get:Rule val world = SyncWorld()

    private suspend fun imported(count: Long) {
        (1..count).forEach { world.store.add(picture(it)) }
        assertEquals(ImportEnd.FINISHED, world.import.run())
        world.phone.now = MADE_UP_TIME + 30 * DAY
        world.store.partiesRead = 0
    }

    private suspend fun markOf(id: Long) = world.rowOf(ref(id)).partyMark

    private fun markNow(sender: Int) = partyMarkOf(picture(1, sender).parties)

    @Test
    fun `a pass asks nothing of old picture messages, and a start asks of every one`() =
        runBlocking<Unit> {
            imported(1_200)
            world.store.replace(ref(1_100), picture(1_100, 2))

            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())
            assertEquals(0 to markNow(1), world.store.partiesRead to markOf(1_100))
            assertEquals(true, world.startup.run().isComplete)

            assertEquals(1_200 to markNow(2), world.store.partiesRead to markOf(1_100))
        }

    @Test
    fun `they are asked of once in a process, a page at a time with the lock free`() =
        runBlocking<Unit> {
            imported(1_200)
            var pages = 0
            world.store.onCall = {
                if (it == "readParties") {
                    assertFalse(world.lock.isHeld)
                    pages++
                }
            }

            assertEquals(PassEnd.CLEAN, world.sync.checkPictures())
            assertEquals(PassEnd.CLEAN, world.sync.checkPictures())

            assertEquals(1_200 to 3, world.store.partiesRead to pages)
        }

    @Test
    fun `a check that was stopped goes on where it was`() =
        runBlocking<Unit> {
            imported(1_200)
            var pages = 0
            world.store.onCall = { if (it == "readParties" && ++pages == 2) throw CancellationException() }
            runCatching { world.sync.checkPictures() }
            world.store.onCall = {}
            world.store.partiesRead = 0

            assertEquals(PassEnd.CLEAN, world.sync.checkPictures())

            assertEquals(700, world.store.partiesRead)
        }

    @Test
    fun `a page whose parties were not told is asked of again at the next start`() =
        runBlocking<Unit> {
            imported(3)
            world.store.replace(ref(2), picture(2, 2))
            world.store.onCall = { if (it == "readParties") world.store.failNext = 1 }
            assertEquals(PassEnd.FAILED, world.sync.checkPictures())
            world.store.onCall = {}

            assertEquals(PassEnd.CLEAN, world.sync.checkPictures())

            assertEquals(markNow(2), markOf(2))
        }
}
