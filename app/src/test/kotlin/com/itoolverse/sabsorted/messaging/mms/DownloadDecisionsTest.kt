package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.AckState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadDecisionsTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun fetching(): MessageRef {
        val notice = world.notice()
        world.fetch(notice)
        return notice
    }

    private fun newRef() =
        MessageRef(
            MessageKind.MMS,
            world
                .inbox()
                .single()
                .ref.id,
        )

    @Test
    fun whatThePersonDidToTheNoticeIsOnTheMessage() {
        val notice = fetching()
        world.note(notice) { copy(starredAt = 5, binAt = 6, identicalCount = 1, decidedAt = 5, decidedSeq = 1) }

        world.answer(textMessage("Hello"))

        val message = world.inbox().single()
        val note = world.notesAt(newRef()).single()
        val prints = printsOf(message, OwnNumbers())
        assertEquals(prints.exact, note.exactPrint)
        assertEquals(prints.fingerprint, note.fingerprint)
        assertEquals(message.dateMs, note.dateMs)
        assertEquals(listOf(5L, 6L), listOf(note.starredAt, note.binAt))
        assertEquals(1, note.identicalCount)
        assertEquals(0, world.notesAt(notice).size)
    }

    @Test
    fun aNoteMadeOfTheMessageInBetweenKeepsItsOwnAndTakesTheRest() {
        val notice = fetching()
        world.note(notice) { copy(starredAt = 5, decidedAt = 5, decidedSeq = 1) }
        world.tables.refusesDeletes = true
        world.answer(textMessage("Hello"))
        // As if the sync had noted the SIM's country of the new message before the notes moved.
        val moved = world.notesAt(newRef()).single()
        assertEquals(5L, moved.starredAt)
    }

    @Test
    fun deleteForeverOfAWaitingNoticeEndsItsFetching() {
        val notice = fetching()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            byteArrayOf(1),
        )

        assertTrue(world.end(notice))

        assertEquals(0, world.rows().size)
        assertEquals(emptyList<String>(), world.fileNames())
        assertEquals(1, world.notices().size)
        world.answer(textMessage("Hello"))
        assertEquals(0, world.inbox().size)
        assertEquals(emptyList<String>(), world.fileNames())
    }

    @Test
    fun aNoticeWithAnUnfinishedDeleteIsNeitherAskedForNorWritten() {
        val notice = fetching()
        world.deleting = setOf(notice.id)

        world.answer(textMessage("Hello"))
        world.recover()
        world.fetch(notice, byPerson = true)

        assertEquals(0, world.inbox().size)
        assertEquals(0, world.drafts().size)
        assertEquals(1, world.port.fetches.size)
    }

    @Test
    fun deleteForeverRemovesTheHiddenRows() {
        val notice = fetching()
        world.tables.refusedParts = 1
        world.tables.refusesUpdates = true
        world.answer(textMessage("Hello"))
        assertEquals(1, world.drafts().size)

        assertTrue(world.end(notice))

        assertEquals(0, world.drafts().size)
        assertEquals(1, world.all().size)
    }

    @Test
    fun deleteForeverOfAMessageWhoseNoticeIsStillThereTakesTheNoticeToo() {
        fetching()
        world.tables.refusesDeletes = true
        world.answer(textMessage("Hello"))
        world.tables.refusesDeletes = false

        assertTrue(world.end(newRef()))

        assertEquals(0, world.notices().size)
        assertEquals(0, world.rows().size)
    }

    @Test
    fun deleteForeverOfAStoredMessageLeavesTheAnswerToBeSent() {
        fetching()
        world.answer(textMessage("Hello"))

        assertTrue(world.end(newRef()))

        assertEquals(AckState.DUE, world.row().ackState)
    }

    @Test
    fun deleteForeverGoesNoFurtherWhereSomethingCannotBeRemovedOrIsNoLongerDue() {
        val notice = fetching()
        assertFalse(world.end(notice) { false })
        world.phone.ready = false
        assertFalse(world.end(notice))
        world.phone.ready = true
        assertEquals(1, world.rows().size)
    }
}
