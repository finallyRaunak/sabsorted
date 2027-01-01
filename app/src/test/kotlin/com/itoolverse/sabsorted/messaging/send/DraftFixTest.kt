package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.model.MessageBox
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

private const val THEIRS = "left by another app"
private const val NEW_KEY = "new:$CHAT"

/** Old boxes, chats whose key changes, text handed in twice, and the file of notes. */
class DraftFixTest {
    private var world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun leave() = world.store.leaveDraft(CHAT, THEIRS, 5_000)

    private fun open(chat: String = CHAT) = runBlocking { drafts.open(chat) }

    private fun save(
        body: String,
        shown: ShownDraft? = null,
        chat: String = CHAT,
    ) = runBlocking {
        val box = BoxText(chat, listOf(CHAT), body, seen = shown?.seen ?: 0, fromStore = shown?.fromStore)
        drafts.save(box, drafts.boxRead())
    }

    private fun append(
        text: String,
        handIn: String = "in $text",
        chat: String = CHAT,
    ) = runBlocking { drafts.appendFromOutside(chat, listOf(CHAT), text, handIn) }

    private fun send() = runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }

    private fun theirs() =
        world.store.rows.values
            .filter { it.box == MessageBox.DRAFT }
            .map { it.body }

    private fun changeKey() {
        world.keyRule = { "new:$it" }
    }

    @Test
    fun aSaveAnswersWithTheDraftAsItIsAfterIt() {
        save("typed")
        append("shared")

        val answer = save("typed more")

        assertEquals("typed more\nshared", answer.draft?.body)
        assertTrue(checkNotNull(answer.draft).seen > 0)
        assertNull(save("", answer.draft).draft)
    }

    @Test
    fun anOldBoxOfAnotherScreenDoesNotBringASentTextBack() {
        val other = save("typed").draft
        send()

        val answer = save("typed", other)

        assertEquals(SaveEnd.OUTDATED, answer.end)
        assertNull(world.draftText())
    }

    @Test
    fun anOldBoxDoesNotBringAClearedTextBack() {
        val other = save("typed").draft
        save("", open())

        val answer = save("typed", other)

        assertEquals(SaveEnd.OUTDATED, answer.end)
        assertNull(world.draftText())
    }

    @Test
    fun aBoxThatStartsAfreshAfterASendSaves() {
        save("typed")
        send()

        assertEquals(SaveEnd.SAVED, save("next").end)
        assertEquals("next", world.draftText())
    }

    @Test
    fun aDraftFollowsItsChatToANewKey() {
        save("typed")
        changeKey()
        world.restart()

        assertEquals("typed", open(NEW_KEY)?.body)

        assertEquals("typed", world.draftText(NEW_KEY))
        assertNull(world.draftText(CHAT))
    }

    @Test
    fun theNoteOfACopyFollowsIt() {
        leave()
        save("edited", open())
        changeKey()
        open(NEW_KEY)

        save("", open(NEW_KEY), NEW_KEY)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun whereBothKeysHaveADraftBothAreKeptOursFirst() {
        save("old")
        changeKey()
        save("new", chat = NEW_KEY)

        assertEquals("new\nold", open(NEW_KEY)?.body)
        assertNull(world.draftText(CHAT))
    }

    @Test
    fun textFromOutsideForANewKeyGoesAfterTheDraftOfTheOld() {
        save("old")
        changeKey()

        append("shared", chat = NEW_KEY)

        assertEquals("old\nshared", world.draftText(NEW_KEY))
    }

    @Test
    fun aDraftWhoseKeyStillStandsIsNotTaken() {
        save("typed")

        assertNull(open("another chat"))

        assertEquals("typed", world.draftText())
    }

    @Test
    fun aProcessThatEndsWhileADraftMovesLosesNothing() {
        for (point in 1..40) {
            world.close()
            world = SendWorld()
            leave()
            save("edited", open())
            changeKey()
            world.dieAt = world.points + point
            runCatching { open(NEW_KEY) }
            world.restart()
            changeKey()

            assertEquals("point $point", "edited", open(NEW_KEY)?.body)
            save("", open(NEW_KEY), NEW_KEY)
            assertEquals("point $point", emptyList<String>(), theirs())
        }
    }

    @Test
    fun aHandInThatArrivesAgainIsTakenOnce() {
        append("shared", "intent")
        append("shared", "intent")
        world.restart()

        assertTrue(append("shared", "intent"))

        assertEquals("shared", world.draftText())
    }

    @Test
    fun aHandInThatWasSentOrClearedStaysSo() {
        append("shared", "intent")
        send()
        world.restart()

        assertTrue(append("shared", "intent"))

        assertNull(world.draftText())
    }

    @Test
    fun aHandInWhoseProcessEndedBeforeItWasSavedIsTaken() {
        for (point in 1..60) {
            world.close()
            world = SendWorld()
            world.dieAt = world.points + point
            runCatching { append("shared", "intent") }
            world.restart()

            append("shared", "intent")

            assertEquals("point $point", "shared", world.draftText())
        }
    }

    @Test
    fun aHandInThatWasOnlyNotedIsTakenAlsoUnderANewKey() {
        world.failStatement("INSERT OR REPLACE INTO `draft`", 1)
        append("shared", "intent")
        changeKey()

        assertTrue(append("shared", "intent", NEW_KEY))

        assertEquals("shared", world.draftText(NEW_KEY))
    }

    @Test
    fun theNotesHoldNoNumberAndNoPrintThatCanBeTriedOut() {
        leave()
        save("edited", open())
        append("shared", "intent")

        val text = world.filesText()

        val digest = MessageDigest.getInstance("SHA-256")
        val told =
            listOf(CHAT, "$CHAT\u0000$THEIRS", "edited", "intent").flatMap {
                listOf(it, Base64.getEncoder().encodeToString(it.toByteArray()), it.sha256(digest))
            }
        told.forEach { assertFalse(it, it in text) }
    }

    private fun String.sha256(digest: MessageDigest) = Base64.getEncoder().encodeToString(digest.digest(toByteArray()))

    @Test
    fun aNotesFileThatCannotBeReadIsNotWrittenOver() {
        leave()
        save("edited", open())
        val before = world.filesText()
        world.failsFileReads = true

        assertEquals(SaveEnd.SAVED, save("typed", chat = "+910000000002").end)
        // Whether there is a copy cannot be told: cleared as any other, and theirs stays.
        assertEquals(SaveEnd.SAVED, save("", open()).end)

        assertEquals(listOf(THEIRS), theirs())
        assertEquals(before, world.filesText())
    }

    @Test
    fun whatWasAppendedAndThenClearedIsNotAddedAgain() {
        append("shared")
        save("", open())

        save("typed", null)

        assertEquals("typed", world.draftText())
    }

    @Test
    fun aClearAnswersWithWhatTheBoxHasSeenSinceSoTypingGoesOn() {
        save("typed")
        val shown = open()
        val cleared = save("", shown)

        val box = BoxText(CHAT, listOf(CHAT), "next", seen = cleared.seen)
        val answer = runBlocking { drafts.save(box, drafts.boxRead()) }

        assertEquals(SaveEnd.SAVED, answer.end)
        assertEquals("next", world.draftText())
    }

    @Test
    fun aTextGivenBackStaysBeforeWhatIsTypedInTheEmptiedBox() {
        save("typed")
        world.undoMs = UNDO_MS
        val tappedAt = drafts.boxRead()
        runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1, drafts.boxRead(), tappedAt, world.sender.leaves()) }
        runBlocking { world.sender.leftTheApp() }
        val box = BoxText(CHAT, listOf(CHAT), "next", seen = tappedAt)

        runBlocking { drafts.save(box, drafts.boxRead()) }

        assertEquals("typed\nnext", world.draftText())
    }

    @Test
    fun aDraftThatCannotBeMovedIsNotTakenForNone() {
        leave()
        save("typed", open())
        changeKey()
        world.failsFiles = true

        assertThrows(DatabaseUnavailable::class.java) { open(NEW_KEY) }

        world.failsFiles = false
        assertEquals("typed", open(NEW_KEY)?.body)
    }

    @Test
    fun aDraftThatMovesUnderAnOpenBoxIsNotWrittenOver() {
        changeKey()
        val box = BoxText(NEW_KEY, listOf(CHAT), "typed", seen = drafts.boxRead())
        save("old")
        append("shared", chat = NEW_KEY)

        runBlocking { drafts.save(box, drafts.boxRead()) }

        assertEquals("old\ntyped\nshared", world.draftText(NEW_KEY))
    }
}
