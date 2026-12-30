// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MessageActsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo

    private fun sms(
        id: Long,
        body: String = "Made-up test message $id.",
        from: String = phoneSender(1),
    ) = storedSms(id = id, address = from, body = body)

    private suspend fun ready() {
        world.seed()
        world.catchUp.run()
    }

    private suspend fun allNotes(): List<MessageDecisionRow> = world.user.dao().notesById((1L..PAGE).toList())

    @Test
    fun starringAndTakingItBackKeepsTheNote() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))

            val starred = repo.setStarred(world.handle(ref), true)

            assertEquals(DecisionOutcome.DONE, starred.outcome)
            assertEquals(world.phone.now, world.noteAt(ref)?.starredAt)
            assertEquals(world.phone.now, world.noteAt(ref)?.decidedAt)
            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            assertEquals(DecisionOutcome.DONE, repo.undo(checkNotNull(starred.undo)))
            assertNull(world.noteAt(ref)?.starredAt)
            assertNotNull(world.noteAt(ref)?.decidedAt)
        }

    @Test
    fun everyActOfThePersonNumbersTheNoteAndWhatTheAppDoesOnItsOwnDoesNot() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))

            suspend fun numbered(): Long? {
                val number = world.noteAt(ref)?.decidedSeq
                val info = checkNotNull(world.user.dao().info())
                assertEquals(info.lastChange, number)
                return number
            }

            repo.setStarred(world.handle(ref), true)
            val starred = checkNotNull(numbered())
            val cleared = repo.setStarred(world.handle(ref), false)
            assertTrue(checkNotNull(numbered()) > starred)
            val before = checkNotNull(numbered())
            repo.undo(checkNotNull(cleared.undo))
            assertTrue(checkNotNull(numbered()) > before)

            val chat = world.rowOf(ref).chatKey
            repo.setArchived(chat, true)
            val archived = checkNotNull(numbered())
            world.writer.unarchive(chat)

            assertNull(world.noteAt(ref)?.archivedAt)
            assertEquals(archived, world.noteAt(ref)?.decidedSeq)
        }

    @Test
    fun anActThatChangesNothingWritesNothing() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))

            val unstarred = repo.setStarred(world.handle(ref), false)

            assertEquals(DecisionOutcome.DONE, unstarred.outcome)
            assertNull(unstarred.undo)
            assertNull(world.noteAt(ref))
            assertEquals(
                0L,
                world.user
                    .dao()
                    .info()
                    ?.lastChange,
            )
        }

    @Test
    fun undoDoesNotTakeBackALaterActThatLooksTheSame() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            repo.setStarred(world.handle(ref), true)
            val unstarred = repo.setStarred(world.handle(ref), false)
            repo.setStarred(world.handle(ref), true)
            repo.setStarred(world.handle(ref), false)

            repo.undo(checkNotNull(unstarred.undo))

            assertNull(world.noteAt(ref)?.starredAt)
        }

    @Test
    fun everyActOnAMessageThatIsAnotherOneNowChangesNothing() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val shown = world.handle(ref)
            world.store.replace(ref, sms(1, "Another made-up message."))

            val outcomes =
                listOf(
                    repo.setStarred(shown, true),
                    repo.moveTo(shown, Category.MONEY, true),
                    repo.moveToBin(listOf(shown)),
                    repo.takeOutOfBin(listOf(shown)),
                    repo.notSpam(listOf(shown)),
                )

            assertTrue(outcomes.all { it.outcome == DecisionOutcome.MESSAGE_CHANGED && it.undo == null })
            assertTrue(allNotes().isEmpty())
            world.store.remove(ref)
            assertEquals(DecisionOutcome.MESSAGE_CHANGED, repo.setStarred(shown, true).outcome)
        }

    @Test
    fun actingOnAReusedIdMakesANewNoteAndLeavesTheOldOneWhole() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val binned = checkNotNull(repo.moveToBin(listOf(world.handle(ref))).undo)
            val old = checkNotNull(world.noteAt(ref))
            world.store.replace(ref, sms(1, "Another made-up message."))

            repo.setStarred(world.handle(ref), true)

            val new = checkNotNull(world.noteAt(ref))
            val kept =
                world.user
                    .dao()
                    .notesById(listOf(old.id))
                    .single()
            assertTrue(new.id != old.id)
            assertNull(new.binAt)
            assertNull(kept.providerId)
            assertEquals(world.phone.now, kept.unmatchedSince)
            assertEquals(old.binAt, kept.binAt)
            assertEquals(old.exactPrint, kept.exactPrint)

            repo.undo(binned)

            assertNull(
                world.user
                    .dao()
                    .notesById(listOf(old.id))
                    .single()
                    .binAt,
            )
            assertNotNull(world.noteAt(ref)?.starredAt)
        }

    @Test
    fun ofTwoEqualMessagesBinningOneLeavesTheOtherShown() =
        runBlocking {
            ready()
            val first = world.receive(sms(1, "Made-up same."))
            val second = world.receive(sms(2, "Made-up same."))

            repo.moveToBin(listOf(world.handle(first)))
            world.catchUp.recomputeAll()

            assertEquals(MessagePlace.BIN, world.placeOf(first))
            assertEquals(MessagePlace.INBOX, world.placeOf(second))
            assertEquals(2, world.noteAt(first)?.identicalCount)
        }

    @Test
    fun equalMessagesAreNotCountedWhenTheStoreDoesNotAnswer() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val shown = world.handle(ref)
            world.store.onCall = { if (it == "readAt") world.store.failNext = 1 }

            repo.moveToBin(listOf(shown))

            assertNotNull(world.noteAt(ref)?.binAt)
            assertNull(world.noteAt(ref)?.identicalCount)
        }

    @Test
    fun takingOutOfTheBinSetsKeptAtAndUndoPutsItBackAsItWas() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            repo.moveToBin(listOf(world.handle(ref)))
            val binAt = world.phone.now
            world.phone.now += 10

            val out = repo.takeOutOfBin(listOf(world.handle(ref)))

            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            assertNull(world.noteAt(ref)?.binAt)
            assertEquals(world.phone.now, world.noteAt(ref)?.keptAt)
            repo.undo(checkNotNull(out.undo))
            assertEquals(binAt, world.noteAt(ref)?.binAt)
            assertEquals(1, world.noteAt(ref)?.identicalCount)
            assertNull(world.noteAt(ref)?.keptAt)
            assertEquals(MessagePlace.BIN, world.placeOf(ref))
        }

    @Test
    fun anActOnSeveralMessagesLeavesOutThoseThatChanged() =
        runBlocking {
            ready()
            val first = world.receive(sms(1))
            val second = world.receive(sms(2))
            val shown = listOf(world.handle(first), world.handle(second))
            world.store.replace(second, sms(2, "Another made-up message."))

            val done = repo.moveToBin(shown)

            assertEquals(DecisionOutcome.DONE, done.outcome)
            assertEquals(MessagePlace.BIN, world.placeOf(first))
            assertNull(world.noteAt(second))
        }

    @Test
    fun aStoreThatDoesNotAnswerChangesNothing() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val shown = world.handle(ref)
            world.store.ready = false

            assertEquals(DecisionOutcome.UNAVAILABLE, repo.setStarred(shown, true).outcome)
            assertEquals(DecisionOutcome.UNAVAILABLE, repo.setArchived(world.rowOf(ref).chatKey, true).outcome)
            assertNull(world.noteAt(ref))
        }

    @Test
    fun aUserDatabaseThatCannotBeWrittenIsSaidSo() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val shown = world.handle(ref)
            world.driver.dieAt = world.driver.steps + 1

            assertEquals(DecisionOutcome.UNAVAILABLE, repo.setStarred(shown, true).outcome)

            world.restart()
            assertNull(world.noteAt(ref))
        }

    @Test
    fun aDecisionWhoseCatchUpFailsIsSavedAndAppliedByTheNext() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            world.catchUpFails = true

            val done = repo.moveToBin(listOf(world.handle(ref)))

            assertEquals(DecisionOutcome.DONE, done.outcome)
            assertNotNull(world.noteAt(ref)?.binAt)
            assertEquals(MessagePlace.INBOX, world.placeOf(ref))
            world.catchUpFails = false
            world.catchUp.run()
            assertEquals(MessagePlace.BIN, world.placeOf(ref))
        }

    @Test
    fun aDeathAtAnyStepOfAnActLeavesBothDatabasesAgreeingAfterTheNextStart() =
        runBlocking {
            var n = 1
            do {
                world.startOver()
                world.catchUp.run()
                val ref = world.receive(sms(1))
                val shown = world.handle(ref)
                world.driver.dieAt = world.driver.steps + n
                val done = runCatching { repo.moveToBin(listOf(shown)) }.getOrNull()
                val died = world.driver.died

                world.restart()
                world.catchUp.run()

                val saved = world.noteAt(ref)?.binAt != null
                val expected = if (saved) MessagePlace.BIN else MessagePlace.INBOX
                assertEquals("at step $n", expected, world.placeOf(ref))
                assertTrue("at step $n", saved || done?.outcome != DecisionOutcome.DONE)
                assertEquals("at step $n", if (saved) "1" else "0", applied())
                n++
            } while (died)
            assertTrue(n > 5)
        }

    private suspend fun applied() = world.derived.dao().state(SyncKey.APPLIED_CHANGE)

    @Test
    fun aDecisionMadeWhileAPageIsBeingWrittenWins() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val shown = world.handle(ref)
            val pageRead = CompletableDeferred<Unit>()
            val decided = CompletableDeferred<Unit>()
            val page =
                launch {
                    world.lock.withLock {
                        val row = world.rowOf(ref)
                        pageRead.complete(Unit)
                        decided.await()
                        // What the page had worked out before the decision was made.
                        world.derived.dao().updateRow(row)
                    }
                }
            pageRead.await()
            val act = async { repo.moveToBin(listOf(shown)) }
            while (world.noteAt(ref) == null) yield()
            decided.complete(Unit)

            assertEquals(DecisionOutcome.DONE, act.await().outcome)
            page.join()
            assertEquals(MessagePlace.BIN, world.placeOf(ref))
        }

    @Test
    fun movingAMessageMovesOnlyItUnlessLaterOnesAreAskedFor() =
        runBlocking {
            ready()
            val first = world.receive(sms(1))
            val second = world.receive(sms(2))

            repo.moveTo(world.handle(first), Category.MONEY, false)

            assertEquals(Category.MONEY, world.rowOf(first).category)
            assertEquals(Category.GENERAL, world.rowOf(second).category)
            assertTrue(
                world.user
                    .dao()
                    .corrections()
                    .isEmpty(),
            )
        }

    @Test
    fun twoChoicesForOneSenderNeverShareATimeAlsoWhenTheClockGoesBack() =
        runBlocking {
            ready()
            val ref = world.receive(sms(1))
            val start = world.phone.now
            repo.moveTo(world.handle(ref), Category.MONEY, true)
            repo.moveTo(world.handle(ref), Category.ORDERS, true)
            world.phone.now = start - 1_000
            val third = repo.moveTo(world.handle(ref), Category.OFFERS, true)

            val rows = world.user.dao().corrections()

            assertEquals(listOf(start, start + 1, start + 2), rows.map { it.createdAt })
            assertEquals(listOf(start + 1, start + 2, null), rows.map { it.removedAt })
            repo.undo(checkNotNull(third.undo))
            val undone = world.user.dao().corrections()
            assertEquals(listOf(start + 1, null, start + 2), undone.map { it.removedAt })
            assertEquals(Category.ORDERS, world.noteAt(ref)?.correctedCategory)
        }

    @Test
    fun aMessageWithoutASenderCanBeMovedButNotForLaterOnes() =
        runBlocking {
            ready()
            val ref = world.receive(storedSms(id = 1, address = null))

            val refused = repo.moveTo(world.handle(ref), Category.MONEY, true)

            assertEquals(DecisionOutcome.NO_SENDER, refused.outcome)
            assertNull(world.noteAt(ref))
            assertEquals(DecisionOutcome.DONE, repo.moveTo(world.handle(ref), Category.MONEY, false).outcome)
        }

    @Test
    fun aNoteGivenItsNewPrintWhileAnActRunsStaysWithItsMessage() =
        runBlocking {
            ready()
            val parts = listOf(textPart(0, "Made-up words."), filePart(1, "made-up-hash"))
            val ref = world.receive(storedMms(id = 1, parts = parts))
            val message = (world.store.read(listOf(ref)) as StoreAnswer.Rows).value.single()
            // Made while the picture could not be read.
            val unread = storedMms(id = 1, parts = listOf(parts[0], filePart(1, null, byteLength = 0)))
            val old = printsOf(unread, OwnNumbers()).exact
            val starred = note(1, kind = MessageKind.MMS, exactPrint = old, starredAt = 1)
            world.user.dao().insertNote(starred.copy(dateMs = message.dateMs))
            val shown = world.handle(ref)
            world.store.onCall = {
                if (it == "readAt") {
                    runBlocking {
                        val kept = checkNotNull(world.noteAt(ref))
                        val now = printsOf(message, OwnNumbers()).exact
                        world.user.dao().updateNote(kept.copy(exactPrint = now, changeSeq = world.nextChange()))
                    }
                }
            }

            world.repo.moveToBin(listOf(shown))

            val kept = allNotes().single()
            assertNotNull(kept.starredAt)
            assertNotNull(kept.binAt)
            assertEquals(ref.id, kept.providerId)
        }
}
