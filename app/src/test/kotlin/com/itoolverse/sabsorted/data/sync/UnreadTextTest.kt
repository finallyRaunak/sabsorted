// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A picture message whose text cannot be read: it may hold a code, so the person's spam rules leave it where
// it is, and once it can be read it is sorted again.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.repository.ListWorld
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val CODE_TEXT = "482915 is your made-up OTP for login zebra. Do not share it with anyone."

private fun textOrUnread(
    text: String?,
    index: Int = 0,
) = if (text == null) StoredPart(index, "text/plain", null, 0, null) else textPart(index, text)

private fun picture(
    text: String?,
    hash: String? = "made-up-hash",
    subject: String? = null,
) = storedMms(
    id = 1,
    parties = listOf(Party(PartyRole.FROM, phoneSender(1))),
    dateMs = MADE_UP_TIME + 600_000,
    subject = subject,
    parts = listOf(textOrUnread(text), filePart(1, hash, byteLength = if (hash == null) 0 else 100)),
    threadId = 1,
)

class UnreadTextTest {
    @get:Rule
    val world = SyncWorld()

    private val lists by lazy { ListWorld(world) }

    private val person by lazy { StoredDecisionRepository(world.databases, world.decisions, world.catchUp) {} }

    private suspend fun imported() {
        lists.message(9, body = "Made-up offer.")
        world.import.run()
    }

    private suspend fun arrived(message: StoredMessage): MessagePlace {
        world.store.add(message)
        world.writer.write(listOf(message), Origin.NEW)
        return world.rowOf(message.ref).placement
    }

    private suspend fun found() =
        StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
            .search("login", SearchFilter(), null, 10)
            .messages
            .size

    @Test
    fun `a sender rule leaves a message whose text cannot be read, and moves one that reads as no code`() =
        runBlocking<Unit> {
            imported()
            lists.spam(1)

            assertEquals(MessagePlace.INBOX, arrived(picture(null)))

            world.reset()
            imported()
            lists.spam(1)
            assertEquals(MessagePlace.SPAM, arrived(picture("Made-up offer zebra.")))
        }

    @Test
    fun `a sender rule made later leaves it too`() =
        runBlocking<Unit> {
            imported()
            arrived(picture(null))

            lists.spam(1)

            assertEquals(MessagePlace.INBOX, world.rowOf(picture(null).ref).placement)
        }

    @Test
    fun `a word rule that its subject matches leaves it`() =
        runBlocking<Unit> {
            imported()
            person.addWordRule(listOf("zebra"))
            world.catchUp.run()

            assertEquals(MessagePlace.INBOX, arrived(picture(null, subject = "Made-up zebra")))
        }

    @Test
    fun `a block and a mark on the message itself still move it`() =
        runBlocking<Unit> {
            imported()
            arrived(picture(null))
            // As a mark that was made before, and followed here.
            world.addNote(picture(null)) { it.copy(markedSpamAt = world.phone.now) }
            world.catchUp.recomputeAll()
            assertEquals(MessagePlace.SPAM, world.rowOf(picture(null).ref).placement)

            lists.block(1)

            assertEquals(MessagePlace.BLOCKED, world.rowOf(picture(null).ref).placement)
        }

    @Test
    fun `once its text can be read it is sorted and found, without an alert or leaving Archive`() =
        runBlocking<Unit> {
            imported()
            arrived(picture(null))
            lists.archive(1)
            lists.spam(1)
            world.store.replace(picture(null).ref, picture(CODE_TEXT))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            val row = world.rowOf(picture(null).ref)
            assertEquals(world.exactOf(picture(CODE_TEXT)), row.exactPrint)
            assertEquals(Category.OTP, row.ruleCategory)
            assertEquals(true to false, row.codeProtected to row.codeAlerted)
            assertEquals(MessagePlace.ARCHIVE, row.placement)
            assertEquals(1, found())
        }

    @Test
    fun `the text is taken as soon as it can be read, though a picture still cannot`() =
        runBlocking<Unit> {
            imported()
            arrived(picture(null, hash = null))
            world.store.replace(picture(null).ref, picture(CODE_TEXT, hash = null))

            world.pass.run()

            assertEquals(true, world.rowOf(picture(null).ref).codeProtected)
            assertEquals(1, found())
        }

    @Test
    fun `a part that stays unreadable makes no pass write`() =
        runBlocking<Unit> {
            imported()
            arrived(picture(null))
            lists.star(picture(null))
            world.pass.run()
            val written = mutableListOf<String>()
            // The statements that bound a transaction are counted too, and write nothing.
            world.driver.onStep = { _, sql -> if ("TRANSACTION" !in sql) written += sql.substringBefore(' ') }

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(emptyList<String>(), written.filter { it != "SELECT" })
        }
}
