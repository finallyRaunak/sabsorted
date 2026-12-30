// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A part of a picture message that could not be read when it was noted, or cannot be read now.

package com.itoolverse.sabsorted.data.sync

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.ListWorld
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.SearchPage
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

internal fun picture(
    hash: String?,
    sender: Int = 1,
    dateMs: Long = MADE_UP_TIME,
    id: Long = 1,
) = storedMms(
    id = id,
    parties = listOf(Party(PartyRole.FROM, phoneSender(sender))),
    dateMs = dateMs,
    parts = listOf(textPart(0, "Made-up caption."), filePart(1, hash, byteLength = if (hash == null) 0 else 100)),
)

internal val UNREAD = picture(null)
internal val READ = picture("made-up-hash")

class RereadPartTest {
    @get:Rule
    val world = SyncWorld()

    private val lists by lazy { ListWorld(world) }

    private val search by lazy {
        StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
    }

    private suspend fun noted(
        message: StoredMessage,
        act: suspend SyncWorld.(StoredMessage) -> Unit,
    ): MessageDecisionRow {
        world.store.add(message)
        world.import.run()
        world.act(message)
        world.catchUp.run()
        return checkNotNull(world.noteAt(message.ref))
    }

    private suspend fun SyncWorld.bin(message: StoredMessage) =
        check(decisions.moveToBin(listOf(handle(message))).outcome == DecisionOutcome.DONE)

    private suspend fun SyncWorld.star(message: StoredMessage) =
        check(decisions.setStarred(handle(message), true).outcome == DecisionOutcome.DONE)

    private suspend fun SyncWorld.archive(message: StoredMessage) =
        check(decisions.setArchived(rowOf(message.ref).chatKey, true).outcome == DecisionOutcome.DONE)

    private suspend fun SyncWorld.correct(message: StoredMessage) =
        check(decisions.moveTo(handle(message), Category.OFFERS, false).outcome == DecisionOutcome.DONE)

    private suspend fun found() = search.search("caption", SearchFilter(), null, 10).messages.size

    // The note has the new prints and is otherwise as it was.
    private suspend fun assertFollowed(
        before: MessageDecisionRow,
        message: StoredMessage,
    ) {
        val prints = printsOf(message, OwnNumbers())
        val after = world.noteById(before.id)
        assertEquals(
            before.copy(exactPrint = prints.exact, fingerprint = prints.fingerprint, changeSeq = after.changeSeq),
            after,
        )
        assertEquals(1, world.allNotes().size)
    }

    private suspend fun assertBinned(moment: String) {
        assertEquals(moment, emptyList<Long>(), lists.chats(MessagePlace.INBOX))
        assertEquals(moment, listOf(1L), lists.chats(MessagePlace.BIN))
        assertEquals(moment, 0, found())
    }

    // Both ways: what was noted, and what is there at the next look.
    private fun bothWays(work: suspend (first: StoredMessage, then: StoredMessage) -> Unit) =
        runBlocking<Unit> {
            work(UNREAD, READ)
            world.reset()
            work(READ, UNREAD)
        }

    @Test
    fun `a star, an archive, a bin entry and a correction stay linked in both directions`() =
        runBlocking<Unit> {
            val acts: List<suspend SyncWorld.(StoredMessage) -> Unit> =
                listOf({ star(it) }, { archive(it) }, { bin(it) }, { correct(it) })
            var first = true
            for (act in acts) {
                for ((then, now) in listOf(UNREAD to READ, READ to UNREAD)) {
                    if (!first) world.reset()
                    first = false
                    val note = noted(then, act)
                    val placed = world.rowOf(then.ref)
                    world.store.replace(then.ref, now)

                    assertEquals(PassEnd.CLEAN, world.pass.run())
                    world.writer.write(listOf(now), Origin.NEW)

                    assertEquals(1L, world.noteById(note.id).providerId)
                    // Back, or for the first time, in full: it applies.
                    world.store.replace(then.ref, READ)
                    world.pass.run()
                    assertFollowed(note, READ)
                    val row = world.rowOf(then.ref)
                    assertEquals(placed.placement to placed.category, row.placement to row.category)
                    world.assertNothingLeft("after")
                }
            }
        }

    @Test
    fun `a bin entry made before a part could be read is at no moment back in the inbox`() =
        runBlocking<Unit> {
            val note = noted(UNREAD) { bin(it) }
            world.store.replace(READ.ref, READ)

            assertBinned("before the pass")
            // As after a death between the two databases: the note has the new prints, the row the old ones.
            val prints = printsOf(READ, OwnNumbers())
            world.user.dao().updateNote(note.copy(exactPrint = prints.exact, fingerprint = prints.fingerprint))
            assertBinned("note ahead of the row")
            world.catchUp.recomputeAll()
            assertBinned("placed from the old row")
            world.pass.run()
            assertBinned("after the pass")
            assertEquals(MessagePlace.BIN, world.rowOf(READ.ref).placement)
        }

    @Test
    fun `the star shows and an act on either reading lands on the same note`() =
        runBlocking<Unit> {
            val note = noted(UNREAD) { star(it) }
            world.store.replace(READ.ref, READ)
            assertEquals(listOf(1L), lists.starred())

            world.star(READ)
            world.bin(UNREAD)

            assertEquals(1, world.allNotes().size)
            assertEquals(1L, world.noteById(note.id).providerId)
            assertEquals(1, world.noteById(note.id).identicalCount)
            world.catchUp.run()
            assertBinned("decided before the pass")
        }

    @Test
    fun `what a row holds goes on when its message is read in full`() =
        runBlocking<Unit> {
            noted(UNREAD) { star(it) }
            world.derived.useWriterConnection { connection ->
                connection.usePrepared("UPDATE message SET code_protected = 1, code_alerted = 1") { it.step() }
            }
            world.store.replace(READ.ref, READ)

            world.pass.run()

            val row = world.rowOf(READ.ref)
            assertEquals(world.exactOf(READ), row.exactPrint)
            assertEquals(true to true, row.codeProtected to row.codeAlerted)
        }

    @Test
    fun `another message at the id does not get the note, readable or not`() =
        bothWays { then, _ ->
            val others = listOf(picture(null, sender = 2), picture("made-up-hash", sender = 2))
            val later = listOf(picture(null, dateMs = MADE_UP_TIME + 1_000))
            (others + later).forEachIndexed { index, other ->
                world.reset()
                val note = noted(then) { bin(it) }
                world.store.replace(then.ref, other)

                world.pass.run()
                world.writer.write(listOf(other), Origin.NEW)

                assertEquals("other $index", MessagePlace.INBOX, world.rowOf(then.ref).placement)
                assertEquals("other $index", listOf(1L), lists.chats(MessagePlace.INBOX))
                assertEquals("other $index", note.exactPrint, world.noteById(note.id).exactPrint)
                // Where nothing but the unread part could tell, the note waits at its id and applies to nothing.
                val cannotTell = index == 0
                if (!cannotTell) assertNull("other $index", world.noteById(note.id).providerId)
            }
        }

    private suspend fun searched(typed: String) = search.search(typed, SearchFilter(), null, 10)

    @Suppress("LongParameterList") // One for each thing that can differ.
    private fun pictureOf(
        first: String?,
        second: String? = null,
        sender: Int = 1,
        subject: String? = "Made-up subject",
        caption: String? = "Made-up caption.",
    ) = storedMms(
        id = 1,
        parties = listOf(Party(PartyRole.FROM, phoneSender(sender))),
        subject = subject,
        parts =
            listOfNotNull(
                caption?.let { textPart(0, it) },
                filePart(1, first, byteLength = if (first == null) 0 else 100),
                second?.let { filePart(2, it) },
            ),
    )

    // [read] in the index, then [now] under its id, which the pass does not look into.
    private suspend fun replacedBy(
        read: StoredMessage,
        now: StoredMessage,
        typed: String,
    ): SearchPage {
        world.store.add(read)
        world.import.run()
        world.store.replace(read.ref, now)
        world.pass.run()
        return searched(typed)
    }

    @Test
    fun `another message with an unread part is never found as the one in the index`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", "made-up-other")
            val others =
                mapOf(
                    "subject" to pictureOf(null, "made-up-other", subject = "Another subject"),
                    "text" to pictureOf(null, "made-up-other", caption = "Another caption."),
                    "picture" to pictureOf(null, "made-up-new"),
                    "fewer parts" to pictureOf(null),
                )
            others.entries.forEachIndexed { index, (name, other) ->
                if (index > 0) world.reset()

                val page = replacedBy(read, other, "subject")

                assertEquals(name, 0, page.messages.size)
                assertEquals(name, false, page.complete)
            }
        }

    // A pass sees who it is from without its parts, and its row is written again.
    @Test
    fun `a message from another sender is found as that sender's while a part cannot be read`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", "made-up-other")
            val other = pictureOf(null, "made-up-other", sender = 2)

            val found = replacedBy(read, other, "subject").messages.single()

            assertEquals(phoneSender(2), found.sender)
            assertEquals(world.rowOf(other.ref).chatKey, found.chatKey)
            assertEquals(true, found.chatKey.endsWith(phoneSender(2)))
            assertEquals(world.exactOf(other), found.handle.exactPrint)
        }

    @Test
    fun `the message itself is found while one of its pictures cannot be read`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", "made-up-other")
            val now = pictureOf(null, "made-up-other")

            val page = replacedBy(read, now, "subject")

            assertEquals(listOf(world.exactOf(now)), page.messages.map { it.handle.exactPrint })
            assertEquals(true, page.complete)
        }

    @Test
    fun `a message with nothing left to compare is left out and the search says so`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", subject = null, caption = null)
            val now = pictureOf(null, subject = null, caption = null)

            val page = replacedBy(read, now, phoneSender(1))

            assertEquals(0, page.messages.size)
            assertEquals(false, page.complete)
        }

    // [read] written and marked as a row that has a code and has alerted it, then [now] written under its id.
    private suspend fun writtenOver(
        read: StoredMessage,
        now: StoredMessage,
    ): Pair<Boolean, Boolean> {
        world.store.add(read)
        world.import.run()
        change("UPDATE message SET code_protected = 1, code_alerted = 1")
        world.store.replace(read.ref, now)
        world.writer.write(listOf(now), Origin.NEW)
        val row = world.rowOf(read.ref)
        return row.codeProtected to row.codeAlerted
    }

    // As above, of a row that a later rule for its sender has left in the inbox (RULE-51).
    private suspend fun placedOver(
        read: StoredMessage,
        now: StoredMessage,
    ): MessagePlace {
        lists.message(9, body = "Made-up offer.")
        world.import.run()
        lists.spam(1)
        world.store.add(read)
        world.writer.write(listOf(read), Origin.IMPORT)
        change("UPDATE message SET placement = 'INBOX', held_seq = 1000 WHERE kind = 'MMS'")
        world.store.replace(read.ref, now)
        world.writer.write(listOf(now), Origin.NEW)
        return world.rowOf(read.ref).placement
    }

    private suspend fun change(sql: String) =
        world.derived.useWriterConnection { connection -> connection.usePrepared(sql) { it.step() } }

    @Test
    fun `another message with an unread part inherits nothing of the row at its id`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", "made-up-other")
            val others =
                mapOf(
                    "sender" to pictureOf(null, "made-up-other", sender = 2),
                    "subject" to pictureOf(null, "made-up-other", subject = "Another subject"),
                    "text" to pictureOf(null, "made-up-other", caption = "Another caption."),
                    "picture" to pictureOf(null, "made-up-new"),
                )
            others.entries.forEachIndexed { index, (name, other) ->
                if (index > 0) world.reset()

                assertEquals(name, false to false, writtenOver(read, other))
            }
            world.reset()
            assertEquals(MessagePlace.SPAM, placedOver(read, others.getValue("subject")))
        }

    @Test
    fun `the message itself keeps what its row holds while a picture cannot be read`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", "made-up-other")
            val now = pictureOf(null, "made-up-other")

            // The alert alone is not taken as given: what cannot be read now may hold another code.
            assertEquals(true to false, writtenOver(read, now))
            world.reset()
            assertEquals(MessagePlace.INBOX, placedOver(read, now))
        }

    @Test
    fun `a fuller reading of the message keeps its alert too`() =
        runBlocking<Unit> {
            val read = pictureOf(null, "made-up-other")

            assertEquals(true to true, writtenOver(read, pictureOf("made-up-hash", "made-up-other")))
        }

    @Test
    fun `an empty subject or text is nothing that was compared`() =
        runBlocking<Unit> {
            listOf("" to null, null to "").forEachIndexed { index, (subject, caption) ->
                if (index > 0) world.reset()
                val read = pictureOf("made-up-hash", subject = subject, caption = caption)
                val now = pictureOf(null, subject = subject, caption = caption)

                val page = replacedBy(read, now, phoneSender(1))

                assertEquals("case $index", 0, page.messages.size)
                assertEquals("case $index", false, page.complete)
            }
        }

    @Test
    fun `where nothing tells, the code stays protected, may be alerted again and is not moved`() =
        runBlocking<Unit> {
            val read = pictureOf("made-up-hash", subject = null, caption = null)
            val now = pictureOf(null, subject = null, caption = null)

            assertEquals(true to false, writtenOver(read, now))
            world.reset()
            assertEquals(MessagePlace.INBOX, placedOver(read, now))
        }
}
