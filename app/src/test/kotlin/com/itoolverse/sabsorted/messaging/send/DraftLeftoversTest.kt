package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.SendState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private const val THEIRS = "left by another app"
private const val NEW_KEY = "new:$CHAT"

/** Notes that cannot be read at an undo, an empty box that showed nothing, and a screen left on an old key. */
class DraftLeftoversTest {
    private var world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun open(chat: String = CHAT) = runBlocking { drafts.open(chat) }

    private fun save(
        body: String,
        shown: ShownDraft? = null,
        seen: Long = shown?.seen ?: 0,
    ) = runBlocking {
        val box = BoxText(CHAT, listOf(CHAT), body, seen = seen, fromStore = shown?.fromStore)
        drafts.save(box, drafts.boxRead())
    }

    private fun append(text: String) = runBlocking { drafts.appendFromOutside(CHAT, listOf(CHAT), text, "in $text") }

    // A copy of another app's draft, noted and in ours.
    private fun copied() {
        world.store.leaveDraft(CHAT, THEIRS, 5_000)
        save("edited", open())
    }

    @Test
    fun anUndoWhileTheNotesCannotBeReadLeavesTheTextAsNotSent() {
        copied()
        world.undoMs = UNDO_MS
        val start = runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) } as SendStart.Waiting
        world.failsFileReads = true

        assertFalse(runBlocking { world.sender.undo(start.sendIds.first()) })

        assertEquals(listOf(SendState.FAILED), world.states())
        assertNull(world.draftText())
    }

    @Test
    fun anEmptyBoxThatShowedNothingDoesNotMakeAnotherBoxOld() {
        val seen = drafts.boxRead()
        save("")

        assertEquals(SaveEnd.SAVED, save("typed", seen = seen).end)
        assertEquals("typed", world.draftText())
    }

    @Test
    fun anEmptyBoxThatShowedNothingClearsNoCopy() {
        copied()
        // As after user.db was made anew: the note of the copy is there, our draft is not.
        runBlocking { world.dao.deleteDraft(CHAT) }
        world.restart()

        save("")

        val theirs =
            world.store.rows.values
                .filter { it.box == MessageBox.DRAFT }
        assertEquals(listOf(THEIRS), theirs.map { it.body })
    }

    @Test
    fun aScreenLeftOnAnOldKeyDoesNotWriteTheAddedTextThereAgain() {
        save("typed")
        val shown = open()
        append("shared")
        world.keyRule = { "new:$it" }
        open(NEW_KEY)

        save("typed more", shown)

        assertEquals("typed\nshared", world.draftText(NEW_KEY))
        assertEquals("typed more", world.draftText(CHAT))
    }
}
