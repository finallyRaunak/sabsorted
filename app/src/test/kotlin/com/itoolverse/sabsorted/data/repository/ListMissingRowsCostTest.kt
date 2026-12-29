// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MESSAGES = 5_000L
private const val CHATS = 20

/** A chat of one message, far down. */
private const val SINGLE = 100L
private const val LONE = 30
private const val PAGE = 30

private const val ARCHIVED = 2
private const val SPAMMED = 3
private const val BLOCKED = 4

/**
 * How many messages of 5,000 the first page of each list reads whole, with no row and with half of them.
 * Twenty chats, and one of a single message; one chat archived, one in Spam, one blocked.
 */
class ListMissingRowsCostTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private fun senderOf(id: Long) = if (id == SINGLE) LONE else 1 + (id % CHATS).toInt()

    private val messages by lazy {
        (1..MESSAGES).map { id ->
            val sender = senderOf(id)
            storedSms(
                id = id,
                address = phoneSender(sender),
                body = "Made-up note $id.",
                dateMs = MADE_UP_TIME + id,
                threadId = sender.toLong(),
            )
        }
    }

    // The decisions are made while the newest messages are indexed; the index is then lost.
    private suspend fun fill() {
        messages.forEach { sync.store.add(it) }
        val newest = messages.takeLast(2 * CHATS)
        world.index(*newest.toTypedArray())
        world.archive(ARCHIVED)
        world.spam(SPAMMED)
        world.block(BLOCKED)
        world.bin(newest.last())
        world.star(newest[newest.size - 2])
        sync.replaceDerived()
    }

    private fun placeOf(sender: Int) =
        when (sender) {
            ARCHIVED -> MessagePlace.ARCHIVE
            SPAMMED -> MessagePlace.SPAM
            BLOCKED -> MessagePlace.BLOCKED
            else -> MessagePlace.INBOX
        }

    private suspend fun row(message: StoredMessage) {
        val sender = senderOf(message.ref.id)
        sync.derived.dao().insertRow(
            messageRow(
                providerId = message.ref.id,
                chatKey = world.key(sender),
                senderKey = world.key(sender),
                listDateMs = message.dateMs,
                exactPrint = printsOf(message, OwnNumbers()).exact,
                threadId = message.threadId,
                placement = placeOf(sender),
            ),
        )
    }

    private val lists =
        buildList<Pair<String, (StoredMessageRepository) -> Pager<*>>> {
            add("chat of 1" to { repository -> repository.chat(world.key(LONE)) })
            add("chat of 250" to { repository -> repository.chat(world.key(1)) })
            add("starred" to { repository -> repository.starred() })
            MessagePlace.entries.forEach { place ->
                add("$place" to { repository -> repository.chats(place) })
            }
            Category.entries.forEach { category ->
                add("tab $category" to { repository -> repository.chats(MessagePlace.INBOX, category) })
            }
        }

    /** Messages read whole and lightly, by list. */
    private suspend fun count(): Map<String, Pair<Int, Int>> =
        lists.associate { (name, pager) ->
            sync.store.messagesRead = 0
            sync.store.partiesRead = 0
            pager(world.repository()).next(PAGE)
            val read = sync.store.messagesRead to sync.store.partiesRead
            name to read
        }

    private fun assertWholeAtMost(
        limits: Map<String, Int>,
        actual: Map<String, Pair<Int, Int>>,
    ) = actual.forEach { (name, read) ->
        val limit = limits[name] ?: 0
        assertTrue("$name: ${read.first} read whole, at most $limit", read.first <= limit)
    }

    @Test
    fun eachListReadsWholeLittleMoreThanItShows() =
        runBlocking {
            fill()
            val none = count()
            sync.derived.withWriteTransaction { messages.filter { it.ref.id % 2 == 0L }.forEach { row(it) } }
            val half = count()

            // A page, the chats of the inbox, or what a note names. A message with a mark of the person is read
            // to see that the mark is its own: where no newer one of its chat shows it, as for a chat in Spam,
            // that is every one of the chat.
            val marked = (MESSAGES / CHATS).toInt() + 2
            val named = mapOf("chat of 1" to 1, "chat of 250" to 40, "starred" to 1, "BIN" to 1)
            val tabs = Category.entries.associate { "tab $it" to marked }
            val hidden = mapOf("SPAM" to 2, "BLOCKED" to 2, "ARCHIVE" to marked)
            assertWholeAtMost(named + tabs + hidden + ("INBOX" to 130), none)
            // Messages with a row are read as with every row, which is most of what these now read.
            val rowed =
                mapOf("INBOX" to 1_100, "tab GENERAL" to 2_550, "SPAM" to marked, "BLOCKED" to marked)
            assertWholeAtMost(named + tabs + hidden + rowed, half)
        }
}
