package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val THEIRS = "left by another app"
private const val OTHER = "+910000000002"
private const val NEW_KEY = "new:$CHAT"

/** A box that cleared, undo while the notes cannot be written, and what the notes may and may not hold back. */
class DraftNotesTest {
    private var world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun leave(chat: String = CHAT) = world.store.leaveDraft(chat, THEIRS, 5_000)

    private fun open(chat: String = CHAT) = runBlocking { drafts.open(chat) }

    private fun save(
        body: String,
        shown: ShownDraft? = null,
        chat: String = CHAT,
        version: Long = drafts.boxRead(),
    ) = runBlocking {
        val box = BoxText(chat, listOf(chat), body, seen = shown?.seen ?: 0, fromStore = shown?.fromStore)
        drafts.save(box, version)
    }

    private fun append(
        text: String,
        chat: String = CHAT,
    ) = runBlocking { drafts.appendFromOutside(chat, listOf(CHAT), text, "in $text") }

    private fun send(chat: String = CHAT) = runBlocking { world.sender.fromBox(chat, listOf(chat), 1) }

    private fun theirs() =
        world.store.rows.values
            .filter { it.box == MessageBox.DRAFT }
            .map { it.body }

    // The first write of all makes the key of the notes; a test that fails a later one does that first.
    private fun failsAfterOneWrite(work: () -> Unit) {
        open("no chat")
        world.failsFilesAfter = 1
        work()
        world.failsFilesAfter = null
    }

    private fun changeKey() {
        world.keyRule = { "new:$it" }
    }

    @Test
    fun whatIsTypedWhileTheClearIsOnItsWayIsSaved() {
        save("typed")
        val shown = open()
        val first = drafts.boxRead()
        val then = drafts.boxRead()

        save("", shown, version = first)
        val answer = save("new", shown, version = then)

        assertEquals(SaveEnd.SAVED, answer.end)
        assertEquals("new", world.draftText())
    }

    @Test
    fun aBoxThatClearedSavesAgainBeforeItTookTheAnswer() {
        save("typed")
        val shown = open()
        save("", shown)

        val answer = save("new", shown)

        assertEquals(SaveEnd.SAVED, answer.end)
        assertEquals("new", world.draftText())
    }

    @Test
    fun theClearedTextOfAnotherAppTypedAgainIsSaved() {
        leave()
        val shown = open()
        save("", shown)

        save(THEIRS, shown)

        assertEquals(THEIRS, world.draftText())
    }

    @Test
    fun anOutdatedBoxIsNotToldThereIsNoDraftWhileOursCannotBeRead() {
        val other = save("typed").draft
        send()
        save("newer")
        world.failNextDatabaseCall()

        assertEquals(SaveEnd.NOT_SAVED, save("typed", other).end)
    }

    // A hand-in that arrived while the message waited, with the note of it not yet settled.
    private fun waitingWithUnsettledHandIn() {
        world.undoMs = UNDO_MS
        save("typed")
        send()
        failsAfterOneWrite { append("shared") }
    }

    @Test
    fun nothingIsGivenBackWhileTheNotesCannotBeSettled() {
        waitingWithUnsettledHandIn()
        world.failsFiles = true

        runBlocking { world.sender.leftTheApp() }
        world.failsFiles = false

        assertEquals(listOf(SendState.FAILED), world.states())
        assertTrue(world.radio.handOvers.isEmpty())
        append("shared")
        assertEquals("shared", world.draftText())
    }

    @Test
    fun aHandInIsSettledBeforeATextIsGivenBack() {
        waitingWithUnsettledHandIn()

        runBlocking { world.sender.leftTheApp() }
        append("shared")

        assertEquals("typed\nshared", world.draftText())
    }

    @Test
    fun aCopyMadeWhileAMessageWaitedIsStillOursAfterUndo() {
        world.undoMs = UNDO_MS
        save("typed")
        send()
        leave()
        val shown = open()
        failsAfterOneWrite { save("edited", shown) }

        runBlocking { world.sender.leftTheApp() }
        save("", open())

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aChatWithNoCopySendsAndClearsWhileTheNotesCannotBeRead() {
        leave(OTHER)
        save("edited", open(OTHER), OTHER)
        world.restart()
        world.failsFileReads = true

        save("typed")
        assertTrue(send() is SendStart.HandedOver)
        save("typed again")
        assertEquals(SaveEnd.SAVED, save("", open()).end)
    }

    @Test
    fun aChatWithNoCopySendsWhileNoKeyCanBeMade() {
        world.failsFiles = true
        save("typed")

        assertTrue(send() is SendStart.HandedOver)
    }

    @Test
    fun aChatWithNoCopySendsAndClearsWhileAnUnsettledHandInCannotBeWritten() {
        failsAfterOneWrite { append("shared") }
        world.failsFiles = true

        assertEquals(SaveEnd.SAVED, save("changed", open()).end)
        assertTrue(send() is SendStart.HandedOver)
        save("again")
        assertEquals(SaveEnd.SAVED, save("", open()).end)
    }

    // The note of the copy stays unsettled: it was written, and the note after the draft was not.
    private fun unsettledCopy(chat: String = CHAT) {
        leave(chat)
        val shown = open(chat)
        failsAfterOneWrite { save("edited", shown, chat) }
    }

    @Test
    fun aDraftWithAnUnsettledCopyIsNotWrittenOverWhileThatCannotBeNoted() {
        unsettledCopy()
        world.failsNextFiles = 1

        assertEquals(SaveEnd.NOT_SAVED, save("other").end)
    }

    @Test
    fun nothingIsAppendedBeforeAnEarlierHandInIsSettled() {
        failsAfterOneWrite { append("first") }
        world.failsNextFiles = 1

        assertFalse(append("second"))
        assertEquals("first", world.draftText())
    }

    @Test
    fun theDraftOfAnotherChatStaysWhereItIs() {
        save("typed")
        changeKey()

        assertNull(open("new:$OTHER"))

        assertEquals("typed", world.draftText())
    }

    private fun filesRow(
        chat: String,
        body: String,
    ) = runBlocking { world.dao.putDraft(DraftRow(chat, CHAT, body, attachmentFiles = "f", updatedAt = 1)) }

    @Test
    fun twoSetsOfFilesStayApart() {
        filesRow(CHAT, "old")
        filesRow(NEW_KEY, "new")
        changeKey()

        assertEquals("new", open(NEW_KEY)?.body)

        assertEquals("old", world.draftText())
    }

    @Test
    fun aDraftMovesOnlyOnceItsOwnNotesAreSettled() {
        failsAfterOneWrite { append("shared") }
        changeKey()
        world.failsNextFiles = 1
        runCatching { open(NEW_KEY) }
        world.failsNextFiles = 0

        open(NEW_KEY)
        append("shared", NEW_KEY)

        assertEquals("shared", world.draftText(NEW_KEY))
    }

    @Test
    fun aDraftMovesOnlyOnceTheNotesOfTheOneThereAreSettled() {
        save("old")
        changeKey()
        failsAfterOneWrite {
            runBlocking {
                drafts.appendFromOutside(
                    "new:$OTHER",
                    listOf(OTHER),
                    "shared",
                    "in shared",
                )
            }
        }
        world.keyRule = { "new:$OTHER" }
        world.failsNextFiles = 1
        runCatching { open("new:$OTHER") }
        world.failsNextFiles = 0

        open("new:$OTHER")
        append("shared", "new:$OTHER")

        assertEquals("shared\nold", world.draftText("new:$OTHER"))
    }

    @Test
    fun aClearedCopyIsNotShownWhileItsNoteCannotBeSettled() {
        leave()
        save("edited", open())
        val shown = open()
        world.failsFilesAfter = 1
        save("", shown)

        assertNull(open())
    }

    @Test
    fun whileTheNotesCannotBeReadNoDraftOfAnotherAppIsShown() {
        leave()
        save("edited", open())
        world.store.refused += StoreCall.DELETE_DRAFT
        send()
        world.answer(0, RESULT_ACCEPTED)
        world.failsFileReads = true

        assertNull(open())
    }

    @Test
    fun aDeathWhileClearingNeverRemovesTheSourceOfADraftThatStayed() {
        for (point in 1..40) {
            world.close()
            world = SendWorld()
            leave()
            save("edited", open())
            val shown = open()
            world.dieAt = world.points + point
            runCatching { save("", shown) }
            world.restart()

            if (open() != null && world.draftText() != null) assertEquals("point $point", listOf(THEIRS), theirs())
        }
    }

    @Test
    fun settlingOneChatLeavesTheNotesOfAnother() {
        unsettledCopy(OTHER)

        open()
        save("", open(OTHER), OTHER)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aKeyThatCannotBeReadIsNotMadeAnew() {
        leave()
        save("edited", open())
        world.restart()
        val before = world.filesText()
        world.failsFileReads = true

        send()

        assertEquals(before, world.filesText())
    }

    @Test
    fun clearingNothingOutdatesNoBox() {
        val opened = drafts.boxRead()
        save("")

        val box = BoxText(CHAT, listOf(CHAT), "typed", seen = opened)
        val answer = runBlocking { drafts.save(box, drafts.boxRead()) }

        assertEquals(SaveEnd.SAVED, answer.end)
    }

    @Test
    fun whatWasAppendedAndSentIsNotAddedToAFreshBox() {
        append("shared")
        runBlocking {
            world.sender.fromBox(
                CHAT,
                listOf(CHAT),
                1,
                checkNotNull(open()).seen,
                drafts.boxRead(),
                world.sender.leaves(),
            )
        }

        save("typed")

        assertEquals("typed", world.draftText())
    }

    // With no draft of ours there is nothing to delete, and so nothing to fail after the clear was noted.
    @Test
    fun anotherAppsDraftIsClearedWithNothingOfOursToDelete() {
        leave()
        val shown = open()
        world.failStatement("DELETE FROM draft", 1)

        assertEquals(SaveEnd.SAVED, save("", shown).end)

        assertEquals(emptyList<String>(), theirs())
    }
}
