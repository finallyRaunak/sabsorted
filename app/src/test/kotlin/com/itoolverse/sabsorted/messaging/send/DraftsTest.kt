package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val WAIT_MS = 4_000L

class DraftsTest {
    private val world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun box(
        body: String,
        seen: Long = 0,
        recipients: List<String> = listOf(CHAT),
    ) = BoxText(CHAT, recipients, body, seen = seen)

    private fun save(
        body: String,
        version: Long = drafts.boxRead(),
        seen: Long = 0,
    ) = runBlocking { drafts.save(box(body, seen), version).end }

    private fun open() = runBlocking { drafts.open(CHAT) }

    private fun append(text: String) = runBlocking { drafts.appendFromOutside(CHAT, listOf(CHAT), text, "in $text") }

    private fun shown() = runBlocking { withTimeout(WAIT_MS) { drafts.observe(CHAT).first() } }

    @Test
    fun aDraftSurvivesANewProcessAndTheLossOfTheRole() {
        assertEquals(SaveEnd.SAVED, save("kept"))
        world.store.hasAccess = false
        world.restart()

        assertEquals("kept", open()?.body)
        assertEquals(listOf(CHAT), open()?.recipients)
        assertEquals("kept", shown()?.body)
        assertEquals(SaveEnd.SAVED, save("kept and more"))
        assertEquals("kept and more", world.draftText())
        // It is in our database alone.
        assertTrue(world.store.rows.isEmpty())
    }

    @Test
    fun aDraftThatCannotBeReadIsNotTakenForNone() {
        save("kept")
        world.failsDatabaseCall = { true }

        assertThrows(DatabaseUnavailable::class.java) { open() }

        world.failsDatabaseCall = { false }
        assertEquals("kept", open()?.body)
    }

    @Test
    fun aDraftWithNoTextAndNoFileIsNoDraft() {
        save("typed")

        assertEquals(SaveEnd.SAVED, save(""))

        assertNull(open())
        assertNull(shown())
    }

    @Test
    fun anOlderSaveThatArrivesLateDoesNotWriteOverANewerOne() {
        val older = drafts.boxRead()
        save("newer")

        assertEquals(SaveEnd.OVERTAKEN, save("older", version = older))

        assertEquals("newer", world.draftText())
    }

    @Test
    fun aSaveThatCannotBeWrittenSaysSoAndKeepsWhatWasThere() {
        save("first")
        world.failStatement("INSERT OR REPLACE INTO `draft`", 1)

        assertEquals(SaveEnd.NOT_SAVED, save("second"))

        assertEquals("first", world.draftText())
    }

    @Test
    fun aSaveWithNoRecipientsKeepsThoseOfTheDraft() {
        save("first")

        runBlocking { drafts.save(box("second", recipients = emptyList()), drafts.boxRead()) }

        assertEquals(listOf(CHAT), open()?.recipients)
    }

    @Test
    fun textFromOutsideGoesAfterTheKeptDraft() {
        save("typed")

        assertTrue(append("shared"))

        assertEquals("typed\nshared", world.draftText())
        assertEquals(listOf(CHAT), open()?.recipients)
    }

    @Test
    fun textFromOutsideMakesADraftWhereThereIsNone() {
        assertTrue(append("shared"))

        assertEquals("shared", world.draftText())
        assertEquals(listOf(CHAT), open()?.recipients)
    }

    @Test
    fun aBoxThatHasNotShownTheOutsideTextDoesNotWriteOverIt() {
        save("typed")
        append("shared")

        // Read after the text was put in, by a box that has not loaded it yet.
        save("typed more")

        assertEquals("typed more\nshared", world.draftText())
    }

    @Test
    fun aBoxThatShowsTheOutsideTextCanTakeItOutAgain() {
        save("typed")
        append("shared")
        val shown = checkNotNull(shown())
        assertTrue(shown.seen > 0)

        save("typed", seen = shown.seen)

        assertEquals("typed", world.draftText())
    }

    @Test
    fun leavingDuringUndoKeepsTheTextAndWhatWasTypedSince() {
        leaveDuringUndo(leftFirst = false)
    }

    @Test
    fun leavingDuringUndoKeepsBothAlsoWhenTheBoxIsReadAfterTheTextCameBack() {
        leaveDuringUndo(leftFirst = true)
    }

    private fun leaveDuringUndo(leftFirst: Boolean) {
        world.undoMs = UNDO_MS
        save("sent")
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }
        if (leftFirst) {
            runBlocking { world.sender.leftTheApp() }
            save("typed since")
        } else {
            save("typed since")
            runBlocking { world.sender.leftTheApp() }
        }

        assertEquals("sent\ntyped since", world.draftText())
        assertTrue(world.radio.handOvers.isEmpty())
    }

    @Test
    fun nothingGoesThatTheBoxHasNotShown() {
        save("typed")
        append("shared")

        val start =
            runBlocking {
                world.sender.fromBox(
                    CHAT,
                    listOf(CHAT),
                    1,
                    seen = 0,
                    tappedAt = drafts.boxRead(),
                    tappedLeaves = 0,
                )
            }

        assertEquals(SendStart.DraftChanged, start)
        assertTrue(world.radio.handOvers.isEmpty())
        assertEquals("typed\nshared", world.draftText())
        val seen = checkNotNull(open()).seen
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1, seen, drafts.boxRead(), world.sender.leaves()) }
        assertEquals(listOf("typed\nshared"), world.radio.handOvers.map { it.parts.joinToString("") })
    }

    @Test
    fun aSentDraftDoesNotComeBackFromALateSave() {
        save("typed")
        val late = drafts.boxRead()
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }

        assertEquals(SaveEnd.OVERTAKEN, save("typed", version = late))

        assertNull(world.draftText())
    }

    @Test
    fun aStoreThatRefusesCostsNoDraft() {
        world.store.refused += StoreCall.entries

        save("typed")
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }

        assertEquals("typed", world.draftText())
        assertTrue(world.sends().none { it.state == SendState.SENT })
    }
}
