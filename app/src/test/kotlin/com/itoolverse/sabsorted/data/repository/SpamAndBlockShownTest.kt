// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.fixtures.SenderType
import com.itoolverse.sabsorted.parser.fixtures.businessSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your made-up OTP for login. Do not share it with anyone."

class SpamAndBlockShownTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun done(act: Decided) = assertEquals(DecisionOutcome.DONE, act.outcome)

    private suspend fun rules() = checkNotNull(world.repo.spamRules().first())

    private suspend fun inbox() = world.chatLines(world.key(1)).map { it.id }

    private suspend fun assertListed(
        inbox: List<Long>,
        spam: List<Long>,
    ) {
        assertEquals("inbox", inbox, world.chatsIn(MessagePlace.INBOX))
        assertEquals("spam", spam, world.chatsIn(MessagePlace.SPAM))
    }

    private suspend fun assertKept() {
        val before = world.everyList()
        world.rebuildFromNothing()
        assertEquals(before, world.everyList())
    }

    @Test
    fun afterNotSpamNeitherAReSortNorARebuildNorANewMessageIsInSpam() =
        runBlocking {
            val old = listOf(world.message(1), world.message(2))
            world.message(3, sender = 2)
            world.importAll()
            done(world.repo.markSpam(world.key(1)))
            assertListed(inbox = listOf(3), spam = listOf(2))
            done(world.repo.notSpam(old.map(world::handle)))
            assertListed(inbox = listOf(3, 2), spam = emptyList())

            // A new contact name makes the sender's messages be sorted again.
            val sortedAt = world.rowOf(1).sortedAt
            world.phone.now += 1_000
            world.phone.contacts = listOf(Contact(phoneSender(1), "Made-up Name"))
            world.sync.onAppOpened()
            assertNotEquals("sorted again", sortedAt, world.rowOf(1).sortedAt)
            assertListed(inbox = listOf(3, 2), spam = emptyList())
            assertKept()

            world.receive(world.message(200))

            assertListed(inbox = listOf(200, 3), spam = emptyList())
            assertEquals(listOf(200L, 2L, 1L), inbox())
            assertEquals(emptyList<SpamRule>(), rules())
            assertKept()
        }

    @Test
    fun removingASenderRuleLetsLaterMessagesInAndBringsBackWhatItAloneHeld() =
        runBlocking {
            world.message(1)
            world.message(2)
            world.importAll()
            done(world.repo.markSpam(world.key(1)))
            world.receive(world.message(200))
            world.receive(world.message(201))
            assertListed(inbox = emptyList(), spam = listOf(201))
            assertEquals(emptyList<Long>(), inbox())

            done(world.repo.removeSpamRule(rules().single()))

            // The two that were marked stay; the two the rule held come back.
            assertEquals(listOf(201L, 200L), inbox())
            assertListed(inbox = listOf(201), spam = listOf(2))
            world.receive(world.message(202))
            assertListed(inbox = listOf(202), spam = listOf(2))
            assertKept()
            world.receive(world.message(203))
            assertEquals(listOf(203L, 202L, 201L, 200L), inbox())
        }

    // Spam before import, after it and while the rows are made again.
    private suspend fun assertInInboxThroughout(spam: List<Long>) {
        assertListed(inbox = listOf(1), spam = spam)
        world.importAll()
        assertListed(inbox = listOf(1), spam = spam)
        world.loseDerived()
        assertListed(inbox = listOf(1), spam = spam)
    }

    @Test
    fun aCodeInTheSubjectOfAPictureMessageKeepsItOutOfSpamAlsoBeforeItIsSorted() =
        runBlocking {
            world.store.add(storedMms(subject = CODE_TEXT))

            done(world.repo.markSpam(world.key(1)))

            assertInInboxThroughout(spam = emptyList())
        }

    @Test
    fun aMarkOnAMessageFoundToHoldACodeNeverShowsItInSpam() =
        runBlocking {
            val code = world.message(1, body = CODE_TEXT)
            val other = world.message(2, sender = 2)
            markedBefore(code)
            markedBefore(other)

            assertInInboxThroughout(spam = listOf(2))
        }

    // A mark that an act would not make now, as other rules or another phone's file can leave one.
    private suspend fun markedBefore(message: StoredMessage) {
        val prints = printsOf(message, OwnNumbers())
        checkNotNull(
            world.keeper.user { user ->
                val info = checkNotNull(user.dao().info())
                user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
                user.dao().insertNote(
                    MessageDecisionRow(
                        kind = message.ref.kind,
                        providerId = message.ref.id,
                        fingerprint = prints.fingerprint,
                        exactPrint = prints.exact,
                        recipe = PRINT_RECIPE,
                        dateMs = message.dateMs,
                        markedSpamAt = 1,
                        decidedAt = 1,
                        changeSeq = info.lastChange + 1,
                    ),
                )
            },
        )
    }

    private fun from(
        id: Long,
        type: SenderType,
        prefix: String = "AX",
        body: String = "Made-up offer number $id.",
    ): StoredMessage =
        storedSms(
            id = id,
            address = businessSender("NILABK", type, prefix),
            body = body,
            dateMs = MADE_UP_TIME + id * 60_000L,
            threadId = id,
        ).also { world.store.add(it) }

    private fun keyOf(message: StoredMessage) =
        checkNotNull(KeyMaker(world.phone, OwnNumbers()).senderKey(message.sender, "IN")).value

    @Test
    fun blockingThePromotionsOfASenderStillShowsItsCodes() =
        runBlocking {
            val offer = from(1, SenderType.PROMOTIONAL)
            from(2, SenderType.TRANSACTIONAL, body = CODE_TEXT)
            world.importAll()

            done(world.repo.setOnList(keyOf(offer), SenderList.BLOCKED, true))
            // The same code and ending through another operator, and the other ending.
            world.receive(from(200, SenderType.PROMOTIONAL, prefix = "BV"))
            world.receive(from(201, SenderType.TRANSACTIONAL, prefix = "BV", body = CODE_TEXT))

            assertEquals(listOf(201L, 2L), world.chatsIn(MessagePlace.INBOX))
            assertEquals(listOf(200L, 1L), world.chatsIn(MessagePlace.BLOCKED))
            assertKept()
            world.receive(from(202, SenderType.TRANSACTIONAL, body = CODE_TEXT))
            world.receive(from(203, SenderType.PROMOTIONAL))
            assertEquals(listOf(202L, 201L), world.chatsIn(MessagePlace.INBOX))
            assertEquals(listOf(203L, 200L), world.chatsIn(MessagePlace.BLOCKED))
        }
}
