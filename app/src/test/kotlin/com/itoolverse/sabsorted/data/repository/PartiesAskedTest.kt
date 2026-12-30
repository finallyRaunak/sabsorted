// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Of which picture messages lists, chats and acts ask the store who they are from or to.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val DAY = 86_400_000L
private const val PICTURES = 300L

private fun picture(
    id: Long,
    sender: Int,
    dateMs: Long = MADE_UP_TIME + id,
) = storedMms(
    id = id,
    parties = listOf(Party(PartyRole.FROM, phoneSender(sender))),
    dateMs = dateMs,
    parts = listOf(textPart(0, "Made-up caption.")),
    threadId = sender.toLong(),
)

private fun StoredMessage.withSender(sender: Int) =
    picture(ref.id, sender).let {
        storedMms(ref.id, it.parties, dateMs, parts = parts, threadId = threadId)
    }

class PartiesAskedTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    /** One SMS from sender 1 and [count] picture messages from sender 2, imported, [daysLater] after them. */
    private suspend fun imported(
        count: Long = PICTURES,
        daysLater: Long = 30,
    ) {
        world.message(1, 1)
        (1..count).forEach { sync.store.add(picture(it, 2)) }
        assertEquals(ImportEnd.FINISHED, sync.import.run())
        sync.phone.now = MADE_UP_TIME + daysLater * DAY
        sync.store.partiesRead = 0
    }

    private fun changeSender(
        id: Long,
        sender: Int,
    ) = sync.store.replace(MessageRef(MessageKind.MMS, id), picture(id, 2).withSender(sender))

    private suspend fun chatOf(
        repository: MessageRepository,
        sender: Int,
    ) = repository.chat(world.key(sender)).all(100).map { it.handle.ref }

    @Test
    fun aChatIsOpenedWithoutAskingOfOldPicturesElsewhere() =
        runBlocking {
            imported()

            assertEquals(listOf(world.ref(1)), chatOf(world.repository(), 1))

            assertEquals(0, sync.store.partiesRead)
        }

    @Test
    fun listsOfOldPicturesAskForNoParties() =
        runBlocking {
            imported()

            world.repository().chats(MessagePlace.INBOX).all(100)
            world.repository().chats(MessagePlace.ARCHIVE).all(100)
            chatOf(world.repository(), 2)

            assertEquals(0, sync.store.partiesRead)
        }

    @Test
    fun anActOnAChatAsksNothingOfOldPicturesElsewhere() =
        runBlocking {
            imported()

            world.archive(1)

            assertEquals(0, sync.store.partiesRead)
        }

    @Test
    fun recentPicturesAndThoseDatedAheadAreAskedOf() =
        runBlocking {
            imported(count = 5, daysLater = 6)
            chatOf(world.repository(), 1)
            val recent = sync.store.partiesRead
            sync.store.partiesRead = 0
            sync.phone.now = MADE_UP_TIME - 30 * DAY

            chatOf(world.repository(), 1)

            assertEquals(5 to 5, recent to sync.store.partiesRead)
        }

    @Test
    fun listsOfOneReadingOfTheStoreAskOnce() =
        runBlocking {
            imported(count = 5, daysLater = 0)
            val repository = world.repository()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { repository.changes().collect {} }

            chatOf(repository, 1)
            chatOf(repository, 1)

            assertEquals(5, sync.store.partiesRead)
            watching.cancelAndJoin()
        }

    @Test
    fun aChangeOfTheStoreHasThemAskedAgain() =
        runBlocking {
            imported(count = 1, daysLater = 0)
            val repository = world.repository()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { repository.changes().collect {} }
            assertEquals(emptyList<MessageRef>(), chatOf(repository, 3))

            changeSender(1, 3)
            yield()

            assertEquals(listOf(MessageRef(MessageKind.MMS, 1)), chatOf(repository, 3))
            watching.cancelAndJoin()
        }

    @Test
    fun aChatListedByAnOldPictureThatChangedOpensToIt() =
        runBlocking {
            imported(count = 1)
            changeSender(1, 3)
            val repository = world.repository()

            val shown = repository.chats(MessagePlace.INBOX).all(100).map { it.chatKey }

            assertEquals(setOf(world.key(1), world.key(3)), shown.toSet())
            assertEquals(listOf(MessageRef(MessageKind.MMS, 1)), chatOf(repository, 3))
        }
}
