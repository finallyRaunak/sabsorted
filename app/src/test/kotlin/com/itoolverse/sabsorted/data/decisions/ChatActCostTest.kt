// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MESSAGES = 4_000L
private const val EVERY = 300L
private const val IN_CHAT = (MESSAGES / EVERY).toInt()
private const val CHAT = 1
private const val OTHERS = 20

/** What an act on one chat reads of a store of 4,000: the messages of that chat whole, and no other. */
class ChatActCostTest {
    @get:Rule val world = DecisionWorld()

    private fun senderOf(id: Long) = if (id % EVERY == 0L) CHAT else 2 + (id % OTHERS).toInt()

    private val messages: List<StoredMessage> =
        (1..MESSAGES).map { id ->
            storedSms(id = id, address = phoneSender(senderOf(id)), dateMs = MADE_UP_TIME + id)
        }

    private suspend fun archiveAndMark() {
        world.seed()
        val key = world.rowFor(messages[EVERY.toInt() - 1]).chatKey
        listOf(
            suspend { world.repo.setArchived(key, true) },
            suspend { world.repo.markSpam(key) },
        ).forEach { act ->
            world.store.messagesRead = 0
            assertEquals(DecisionOutcome.DONE, act().outcome)
            val read = world.store.messagesRead
            assertTrue("$read read whole, at most $IN_CHAT", read <= IN_CHAT)
        }
        val noted =
            world.user
                .dao()
                .archivedNotes(0, MESSAGES.toInt())
                .map { it.providerId }
        assertEquals((1..IN_CHAT).map { it * EVERY }, noted.filterNotNull().sorted())
    }

    @Test
    fun withNoRow() =
        runBlocking {
            messages.forEach { world.store.add(it) }
            archiveAndMark()
        }

    @Test
    fun withEveryRow() =
        runBlocking {
            world.derived.withWriteTransaction { messages.forEach { world.receive(it) } }
            archiveAndMark()
        }
}
