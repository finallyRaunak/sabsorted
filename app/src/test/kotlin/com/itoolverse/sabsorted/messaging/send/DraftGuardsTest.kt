package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.messaging.fake.FakeRow
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val THEIRS = "left by another app"
private const val OTHER = "+910000000002"

/** What keeps the draft of another app, and our own, from being lost or coming back. */
class DraftGuardsTest {
    private var world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun leave(
        body: String = THEIRS,
        address: String = CHAT,
        dateMs: Long = 5_000,
    ) = world.store.leaveDraft(address, body, dateMs)

    private fun open(chat: String = CHAT) = runBlocking { drafts.open(chat) }

    private fun save(
        body: String,
        shown: ShownDraft? = null,
        chat: String = CHAT,
    ) = runBlocking {
        val box = BoxText(chat, listOf(chat), body, seen = shown?.seen ?: 0, fromStore = shown?.fromStore)
        drafts.save(box, drafts.boxRead()).end
    }

    private fun append(text: String) = runBlocking { drafts.appendFromOutside(CHAT, listOf(CHAT), text, "in $text") }

    private fun send(to: List<String> = listOf(CHAT)) = runBlocking { world.sender.fromBox(CHAT, to, 1) }

    private fun theirs() =
        world.store.rows.values
            .filter { it.box == MessageBox.DRAFT }
            .map { it.body }

    private fun rewrite(
        id: Long,
        body: String,
        dateMs: Long = 5_000,
    ) {
        world.store.rows[id] = FakeRow(CHAT, body, dateMs, null, MessageBox.DRAFT)
    }

    @Test
    fun aDraftRewrittenByItsAppAndAppendedIsInOursBeforeItIsRemoved() {
        val id = leave("old text")
        val shown = open()
        rewrite(id, "new text")
        append("shared")

        save("old text, edited", shown)

        val ours = checkNotNull(world.draftText())
        assertTrue(ours, "new text" in ours.split("\n"))
    }

    @Test
    fun aClearThatCannotBeNotedIsNotSavedAndTheTextStays() {
        leave()
        save("edited", open())
        world.failsFiles = true

        val end = save("", open())

        assertEquals(SaveEnd.NOT_SAVED, end)
        assertEquals("edited", world.draftText())
    }

    @Test
    fun aProcessThatEndsWhileClearingNeverBringsTheOldTextBack() {
        for (point in 1..40) {
            world.close()
            world = SendWorld()
            leave()
            save("edited", open())
            val shown = open()
            world.staysDead = true
            world.dieAt = world.points + point
            val end = runCatching { save("", shown) }.getOrNull()
            world.restart()

            val after = open()?.body

            assertTrue("point $point: $after", after == null || (end != SaveEnd.SAVED && after == "edited"))
        }
    }

    @Test
    fun aClearedDraftStaysClearedWhenTheFileFailsAfterTheFirstWrite() {
        leave()
        save("edited", open())
        world.failsFilesAfter = 1

        val end = save("", open())
        world.failsFilesAfter = null

        assertEquals(SaveEnd.SAVED, end)
        save("another", null)
        save("", open())
        assertEquals(null, open()?.body)
    }

    @Test
    fun clearingOneChatLeavesTheCopyOfAnother() {
        leave()
        save("edited", open())

        save("unrelated", chat = OTHER)
        save("", open(OTHER), OTHER)

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun clearingANewerDraftLeavesTheSourceOfAFailedSend() {
        leave()
        save("edited", open())
        send()
        world.answer(0, 1)

        save("newer")
        save("", open())

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun aMessageSentToOnlySomeKeepsItsSource() {
        leave()
        save("edited", open())
        send(listOf(CHAT, OTHER))
        world.answer(0, RESULT_ACCEPTED)
        world.answer(1, 1)

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun whileTheSendsCannotBeReadNothingIsTakenForSent() {
        leave()
        save("edited", open())
        send()
        world.failsDatabaseCall = { true }

        runBlocking { drafts.removeSent() }

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun aClearThatWasNotSavedRemovesNothing() {
        leave()
        save("edited", open())
        val shown = open()
        world.failStatement("DELETE FROM draft", 1)

        val end = save("", shown)
        runBlocking { world.sender.recover() }

        assertEquals(SaveEnd.NOT_SAVED, end)
        assertEquals(listOf(THEIRS), theirs())
        assertEquals("edited", open()?.body)
    }

    @Test
    fun aRemovalIsNotForgottenWhileTheStoreCannotBeRead() {
        leave()
        world.store.refused += StoreCall.DELETE_DRAFT
        save("", open())
        world.store.refused += StoreCall.DRAFTS
        runBlocking { world.sender.recover() }
        world.store.refused.clear()

        runBlocking { world.sender.recover() }

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aLaterSaveThatFailsDoesNotForgetTheEarlierCopy() {
        leave()
        val shown = open()
        save("edited", shown)
        world.failStatement("INSERT OR REPLACE INTO `draft`", 1)
        save("edited again", shown)

        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun editingACopyBackToTheirTextSavesIt() {
        leave()
        val shown = open()
        save("edited", shown)

        save(THEIRS, shown)

        assertEquals(THEIRS, world.draftText())
    }

    @Test
    fun openingAChatTriesARemovalAgain() {
        leave()
        world.store.refused += StoreCall.DELETE_DRAFT
        save("", open())
        world.store.refused.clear()

        open()

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun anEmptyBoxThatShowedNothingClearsNothing() {
        leave()
        save("edited", open())
        send()
        world.answer(0, 1)
        // As where the person deleted the failed message.
        runBlocking { world.sends().forEach { world.dao.deleteSend(it.id) } }

        save("")

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun textFromOutsideIsNotTakenWhereTheCopyCannotBeNoted() {
        // So that the key of the notes is there, and only their writing fails.
        runBlocking { drafts.appendFromOutside(OTHER, listOf(OTHER), "earlier", "earlier") }
        leave()
        world.failsFiles = true

        assertFalse(append("shared"))

        assertEquals(null, world.draftText())
    }

    @Test
    fun textFromOutsideIsKeptWhileTheStoreCannotBeReadAndTheirsIsLeft() {
        leave()
        world.store.refused += StoreCall.DRAFTS

        assertTrue(append("shared"))
        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun aDraftOfAnotherDateIsAnotherDraft() {
        val id = leave()
        save("edited", open())
        rewrite(id, THEIRS, dateMs = 6_000)

        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun nothingIsSentWhileTheCopyCannotBeNoted() {
        leave()
        save("edited", open())
        world.failsFiles = true

        assertEquals(SendStart.NotSaved, send())

        assertTrue(world.radio.handOvers.isEmpty())
        assertEquals("edited", world.draftText())
    }

    @Test
    fun observingWaitsForTheSendLockAndReadsWhatIsThereThen() =
        runBlocking {
            save("first")
            world.lock.lock()
            val seen =
                CoroutineScope(Dispatchers.Unconfined).async(start = CoroutineStart.UNDISPATCHED) {
                    drafts.observe(CHAT).first()
                }
            // Long enough for a read that did not wait for the lock.
            assertNull(withTimeoutOrNull(500) { seen.await() })
            world.dao.putDraft(world.draftRow("second"))
            world.lock.unlock()

            assertEquals("second", withTimeout(4_000) { seen.await() }?.body)
        }
}
