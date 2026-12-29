// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.model.MessagePlace
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ArchiveShownTest {
    @get:Rule val world = KeeperWorld()

    private val first by lazy { world.message(1) }
    private val second by lazy { world.message(2) }
    private val newest by lazy { world.message(3) }

    private suspend fun fill() {
        listOf(first, second, newest)
        world.message(4, sender = 2)
        world.importAll()
    }

    private suspend fun done(act: Decided) = assertEquals(DecisionOutcome.DONE, act.outcome)

    private suspend fun archive(sender: Int = 1) = done(world.repo.setArchived(world.key(sender), true))

    private suspend fun assertListed(
        inbox: List<Long>,
        archive: List<Long>,
        bin: List<Long> = emptyList(),
    ) {
        assertEquals("inbox", inbox, world.chatsIn(MessagePlace.INBOX))
        assertEquals("archive", archive, world.chatsIn(MessagePlace.ARCHIVE))
        assertEquals("bin", bin, world.chatsIn(MessagePlace.BIN))
    }

    private suspend fun places(sender: Int = 1) = world.chatLines(world.key(sender)).map { it.id to it.place }

    private fun all(
        place: MessagePlace,
        vararg ids: Long,
    ) = ids.map { it to place }

    /** The same lists once derived.db has been made again. */
    private suspend fun assertKept() {
        val before = world.everyList()
        world.rebuildFromNothing()
        assertEquals(before, world.everyList())
    }

    @Test
    fun messagesOfAnArchivedChatTakenOutOfTheBinAreInArchiveAgain() =
        runBlocking {
            fill()
            archive()
            val binned = listOf(world.handle(newest), world.handle(first))
            done(world.repo.moveToBin(binned))
            assertListed(inbox = listOf(4), archive = listOf(2), bin = listOf(3))
            assertKept()

            done(world.repo.takeOutOfBin(binned))

            assertListed(inbox = listOf(4), archive = listOf(3))
            assertEquals(all(MessagePlace.ARCHIVE, 3, 2, 1), places())
            assertKept()
        }

    @Test
    fun theOnlyMessageOfAnArchivedChatTakenOutOfTheBinIsInArchiveAgain() =
        runBlocking {
            fill()
            archive(sender = 2)
            val only = listOf(world.handle(world.lateMessage(4)!!))
            done(world.repo.moveToBin(only))
            assertListed(inbox = listOf(3), archive = emptyList(), bin = listOf(4))

            done(world.repo.takeOutOfBin(only))

            assertListed(inbox = listOf(3), archive = listOf(4))
            assertKept()
        }

    @Test
    fun binningTheNewestMessageOfAnArchivedChatLeavesTheChatInArchive() =
        runBlocking {
            fill()
            archive()

            done(world.repo.moveToBin(listOf(world.handle(newest))))

            assertListed(inbox = listOf(4), archive = listOf(2), bin = listOf(3))
            assertKept()
        }

    @Test
    fun binningTheMessageThatBroughtAChatBackDoesNotSendTheChatToArchive() =
        runBlocking {
            fill()
            archive()
            val later = world.message(200)
            world.receive(later)
            assertListed(inbox = listOf(200, 4), archive = emptyList())

            done(world.repo.moveToBin(listOf(world.handle(later))))

            assertListed(inbox = listOf(4, 3), archive = emptyList(), bin = listOf(200))
            assertEquals(all(MessagePlace.INBOX, 3, 2, 1), places())
            assertKept()
        }

    @Test
    fun movingAChatBackReachesMessagesOnBothSidesOfTheMarkWithAndWithoutRows() =
        runBlocking {
            fill()
            // In the store, and not yet read by the app: they have no row.
            world.message(5)
            // The phone's clock stands between the messages, so some are dated after the mark.
            world.phone.now = second.dateMs
            archive()
            assertListed(inbox = listOf(4), archive = listOf(5))
            assertEquals(all(MessagePlace.ARCHIVE, 5, 3, 2, 1), places())
            // Found after the mark was made, newer than it, and not marked.
            val unmarked = world.message(6)

            done(world.repo.setArchived(world.key(1), false))

            assertListed(inbox = listOf(6, 4), archive = emptyList())
            assertEquals(all(MessagePlace.INBOX, 6, 5, 3, 2, 1), places())
            // No mark is left that could take the chat back once the newest messages are gone.
            done(world.repo.moveToBin(listOf(world.handle(unmarked))))
            assertListed(inbox = listOf(5, 4), archive = emptyList(), bin = listOf(6))
            world.sync.onStoreChanged()
            assertKept()
            assertListed(inbox = listOf(5, 4), archive = emptyList(), bin = listOf(6))
        }
}
