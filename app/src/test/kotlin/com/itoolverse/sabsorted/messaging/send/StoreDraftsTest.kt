package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val THEIRS = "left by another app"

/** A draft that another app left in Android's store. */
class StoreDraftsTest {
    private val world = SendWorld()
    private val drafts get() = world.sender.drafts

    @After
    fun close() = world.close()

    private fun leave(
        body: String = THEIRS,
        address: String = CHAT,
        dateMs: Long = 5_000,
        threadId: Long? = null,
    ) = world.store.leaveDraft(address, body, dateMs, threadId)

    private fun open(threadIds: Set<Long> = emptySet()) = runBlocking { drafts.open(CHAT, threadIds) }

    private fun save(
        body: String,
        shown: ShownDraft?,
    ) = runBlocking {
        val box = BoxText(CHAT, listOf(CHAT), body, seen = shown?.seen ?: 0, fromStore = shown?.fromStore)
        drafts.save(box, drafts.boxRead()).end
    }

    @Test
    fun itCanBeSentAsItIs() {
        leave()
        val shown = open()

        val box = BoxText(CHAT, listOf(CHAT), THEIRS, fromStore = shown?.fromStore, isForSend = true)
        runBlocking { drafts.save(box, drafts.boxRead()) }
        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(listOf(THEIRS), world.radio.handOvers.map { it.parts.joinToString("") })
        assertEquals(emptyList<String>(), theirs())
    }

    private fun send() = runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), 1) }

    private fun theirs() =
        world.store.rows.values
            .filter { it.box == MessageBox.DRAFT }
            .map { it.body }

    @Test
    fun itIsShownWhenTheChatIsOpenedAndNothingIsChanged() {
        leave()

        assertEquals(THEIRS, open()?.body)
        assertEquals(listOf(CHAT), open()?.recipients)
        // The screen is left without a key pressed.
        assertEquals(SaveEnd.SAVED, save(THEIRS, open()))

        assertNull(world.draftText())
        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun theNewestOfThisChatIsShownAndOurOwnBeforeIt() {
        leave("old", dateMs = 4_000)
        leave("new", dateMs = 6_000)
        leave("of somebody else", address = "+910000000002", dateMs = 7_000)

        assertEquals("new", open()?.body)

        world.draft("ours")
        assertEquals("ours", open()?.body)
        assertNull(open()?.fromStore)
    }

    @Test
    fun oneThatNamesNoAddressIsFoundByItsThread() {
        leave(address = "", threadId = 9)

        assertNull(open())
        assertEquals(THEIRS, open(setOf(9))?.body)
    }

    @Test
    fun itIsCopiedOnTheFirstEditAndStaysInTheStoreUntilSent() {
        leave()

        save("$THEIRS, edited", open())

        assertEquals("$THEIRS, edited", world.draftText())
        assertEquals(listOf(THEIRS), theirs())
        world.restart()
        assertEquals("$THEIRS, edited", open()?.body)
    }

    @Test
    fun itIsRemovedOnceTheMessageIsSent() {
        leave()
        save("$THEIRS, edited", open())
        world.restart()
        send()

        // Handed over is not yet sent.
        assertEquals(listOf(THEIRS), theirs())
        assertNull(open())
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun itStaysAndIsNotShownWhileTheMessageMayNotHaveGone() {
        leave()
        save("$THEIRS, edited", open())
        send()
        world.answer(0, 1)

        assertNull(open())
        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun whenTheUndoneTextIsSentLaterItIsStillRemoved() {
        leave()
        world.undoMs = UNDO_MS
        save("$THEIRS, edited", open())
        send()
        runBlocking { world.sender.leftTheApp() }
        world.undoMs = 0
        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun itIsRemovedWhenThePersonClearsTheText() {
        leave()
        val shown = open()

        save("", shown)

        assertNull(open())
        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aRemovalThatFailsIsTriedAgainAndTheDraftIsNotShownMeanwhile() {
        leave()
        world.store.refused += StoreCall.DELETE_DRAFT
        save("", open())

        assertNull(open())
        assertEquals(listOf(THEIRS), theirs())
        world.store.refused.clear()
        runBlocking { world.sender.recover() }

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun oneThatItsAppChangedSinceIsLeftAlone() {
        val id = leave()
        save("$THEIRS, edited", open())
        world.store.rows.remove(id)
        leave("written anew")
        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(listOf("written anew"), theirs())
        assertEquals("written anew", open()?.body)
    }

    @Test
    fun textFromOutsideGoesAfterIt() {
        leave()

        runBlocking { drafts.appendFromOutside(CHAT, listOf(CHAT), "shared", "in") }

        assertEquals("$THEIRS\nshared", world.draftText())
        send()
        world.answer(0, RESULT_ACCEPTED)
        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aBoxThatShowsItWhenTextArrivesKeepsBothOnce() {
        leave()
        val shown = open()
        runBlocking { drafts.appendFromOutside(CHAT, listOf(CHAT), "shared", "in") }

        save("$THEIRS, edited", shown)

        assertEquals("$THEIRS, edited\nshared", world.draftText())
    }

    @Test
    fun aCopyThatCannotBeNotedIsNotSaved() {
        leave()
        world.failsFiles = true

        assertEquals(SaveEnd.NOT_SAVED, save("edited", open()))

        assertEquals(listOf(THEIRS), theirs())
        assertNull(world.draftText())
    }

    @Test
    fun aCopyThatWasNeverSavedCostsTheOtherDraftNothing() {
        leave()
        val shown = open()
        world.failStatement("INSERT OR REPLACE INTO `draft`", 1)
        assertEquals(SaveEnd.NOT_SAVED, save("edited", shown))

        // Another text, never having held theirs, is typed, sent and another cleared.
        save("ours", null)
        send()
        world.answer(0, RESULT_ACCEPTED)
        save("more", null)
        save("", null)

        assertEquals(listOf(THEIRS), theirs())
    }

    @Test
    fun aCopyWhoseProcessEndedRightAfterItIsStillRemovedOnceSent() {
        leave()
        val shown = open()
        // The first write of the file notes the copy, the second would confirm it.
        world.diesAtFileWrite = 2
        runCatching { save("edited", shown) }
        world.restart()
        assertEquals("edited", world.draftText())

        send()
        world.answer(0, RESULT_ACCEPTED)

        assertEquals(emptyList<String>(), theirs())
    }

    @Test
    fun aDraftNobodyTouchedIsNeverRemoved() {
        leave()
        world.draft("ours")
        send()
        world.answer(0, RESULT_ACCEPTED)
        world.draft("")

        assertEquals(listOf(THEIRS), theirs())
    }
}
