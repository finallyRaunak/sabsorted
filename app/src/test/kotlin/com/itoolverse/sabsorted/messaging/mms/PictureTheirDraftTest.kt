package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import com.itoolverse.sabsorted.messaging.send.BoxText
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.SaveEnd
import com.itoolverse.sabsorted.messaging.send.SendStart
import com.itoolverse.sabsorted.messaging.send.ShownDraft
import com.itoolverse.sabsorted.messaging.send.boxRead
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val THEIRS = "made up elsewhere"

/** Files attached where another app left a draft, and what a box with an old view may do then. */
class PictureTheirDraftTest {
    private val phone = PictureWorld()
    private val drafts get() = phone.world.sender.drafts

    private fun leave(address: String = ASHA) = phone.world.store.leaveDraft(address, THEIRS, 5_000, THREAD)

    private fun open(
        chat: String = ASHA,
        threads: Set<Long> = setOf(THREAD),
    ) = runBlocking { drafts.open(chat, threads) }

    private fun save(
        body: String,
        shown: ShownDraft?,
        chat: String = ASHA,
        isForSend: Boolean = false,
    ) = runBlocking {
        val box =
            BoxText(
                chat,
                listOf(ASHA),
                body,
                seen = shown?.seen ?: 0,
                fromStore = shown?.fromStore,
                isForSend = isForSend,
            )
        drafts.save(box, drafts.boxRead())
    }

    private fun attach(
        chat: String = ASHA,
        threads: Set<Long> = setOf(THREAD),
    ) = runBlocking {
        phone.attachments.attach(chat, listOf(ASHA), TextPick(photo(4000), "image/jpeg", "a.jpg"), 1, threads)
    }

    private fun added(
        chat: String = ASHA,
        threads: Set<Long> = setOf(THREAD),
    ) = (attach(chat, threads) as AttachEnd.Added).file

    private fun remove(
        file: String,
        chat: String = ASHA,
    ) = runBlocking { phone.attachments.remove(chat, file) }

    private fun send(
        seen: Long,
        chat: String = ASHA,
    ) = phone.send(ASHA, chat = chat, seen = seen)

    private fun theirs() =
        phone.world.store.rows.values
            .filter { it.box == MessageBox.DRAFT }
            .map { it.body }

    @Test
    fun attachingTakesTheDraftThatIsShownIntoOurs() =
        phone.use {
            leave()
            open()

            added()

            assertEquals(THEIRS, phone.draftRow(ASHA)?.body)
            assertEquals(THEIRS, open()?.body)
            send(open()!!.seen)
            assertEquals(listOf(THEIRS), phone.given.single().texts)
            phone.answer(0, RESULT_ACCEPTED)
            assertEquals(emptyList<String>(), theirs())
            assertNull(open())
        }

    @Test
    fun aDraftThatNamesNoAddressIsTakenByTheChatsThreads() =
        phone.use {
            leave("")

            added()

            assertEquals(THEIRS, phone.draftRow(ASHA)?.body)
        }

    @Test
    fun textSharedAfterTheFileJoinsTheDraftThatWasTaken() =
        phone.use {
            leave()
            added()

            runBlocking { drafts.appendFromOutside(ASHA, listOf(ASHA), "shared", "made-up hand-in") }

            assertEquals("$THEIRS\nshared", phone.draftRow(ASHA)?.body)
        }

    @Test
    fun aFileIsNotAttachedWhereTheDraftCannotBeNoted() =
        phone.use {
            leave()
            phone.world.failsFiles = true

            assertEquals(AttachEnd.NotSaved, attach())

            assertNull(phone.draftRow(ASHA))
            assertEquals(emptySet<String>(), phone.fileNames())
            assertEquals(listOf(THEIRS), theirs())
        }

    @Test
    fun attachingGathersTheDraftOfAnOldKeyFirst() =
        phone.use {
            save("typed", null, chat = GROUP)
            phone.world.keyRule = { "new" }

            added(chat = "new")

            assertEquals("", phone.draftRow(GROUP)?.body.orEmpty())
        }

    @Test
    fun aFileIsNotAttachedWhereTheNotesCannotBeRead() =
        phone.use {
            leave()
            // So that there is a file of notes to read.
            runBlocking { drafts.appendFromOutside(RAVI, listOf(RAVI), "shared", "made-up hand-in") }
            phone.world.failsFileReads = true

            assertEquals(AttachEnd.NotSaved, attach())

            assertNull(phone.draftRow(ASHA))
        }

    @Test
    fun aFileIsNotAttachedWhereTheirDraftsCannotBeAskedFor() =
        phone.use {
            leave()
            phone.world.store.refused += StoreCall.DRAFTS

            assertEquals(AttachEnd.NotSaved, attach())

            assertNull(phone.draftRow(ASHA))
            assertEquals(emptySet<String>(), phone.fileNames())
        }

    @Test
    fun aFileIsAttachedWithoutTheRole() =
        phone.use {
            leave()
            phone.world.store.hasAccess = false

            added()

            assertEquals("", phone.draftRow(ASHA)?.body)
        }

    // Files that an undo gives back are not told by a box that clears its text without having seen them.
    @Test
    fun aClearDoesNotLetAnotherBoxSendWhatWasGivenBack() =
        phone.use {
            phone.choices = PictureChoices(undoMs = 5_000)
            added(chat = GROUP)
            val waiting = phone.send() as PictureStart.Waiting
            val first = save("typed", null, chat = GROUP).draft
            val second = open(GROUP)!!
            runBlocking { phone.sender.undo(waiting.sendId) }
            save("", first, chat = GROUP)

            assertEquals(PictureStart.DraftChanged, send(second.seen, chat = GROUP))
        }

    // The box showed their draft, and the file went in without finding it.
    @Test
    fun aTextClearedBesideFilesStaysCleared() =
        phone.use {
            leave("")
            val shown = open()
            val file = added(threads = emptySet())

            assertEquals(SaveEnd.SAVED, save("", shown).end)
            remove(file)

            assertNull(open())
        }

    @Test
    fun theirDraftNeverComesBackOnceClearedInWhateverOrder() {
        listOf("clear remove", "remove clear", "clear send", "clear remove send").forEach { order ->
            PictureTheirDraftTest().run { phone.use { clearedThen(order) } }
        }
    }

    private fun clearedThen(order: String) {
        leave()
        open()
        val file = added()
        var shown = open()
        order.split(" ").forEach { act ->
            when (act) {
                "clear" -> save("", shown)
                "remove" -> remove(file)
                else -> send(shown?.seen ?: drafts.boxRead())
            }
            shown = open()
        }
        assertTrue(order, open()?.body.orEmpty().isEmpty())
    }

    @Test
    fun aDeathAtAnyWriteOfAClearBringsNothingBackTwice() = listOf(true, false).forEach(::dieAtEachPoint)

    private fun dieAtEachPoint(isFound: Boolean) {
        var point = 1
        while (PictureTheirDraftTest().run { phone.use { diedInClear(isFound, point) } }) point++
    }

    /** False when the clear ran to its end before [point]. */
    private fun diedInClear(
        isFound: Boolean,
        point: Int,
    ): Boolean {
        leave("")
        val shown = open()
        val file = added(threads = if (isFound) setOf(THREAD) else emptySet())
        val box = if (isFound) open() else shown
        phone.world.dieAt = phone.world.points + point
        try {
            save("", box)
        } catch (ignored: Killed) {
            // The process ended.
        }
        // What catches the death may answer "not saved" instead of throwing it on.
        val died = phone.world.points >= phone.world.dieAt
        phone.world.dieAt = Int.MAX_VALUE
        phone.restart()
        remove(file)
        // A clear that ran to its end is kept; one cut short may leave the text to be seen.
        if (!died) assertNull("$isFound", open())
        open()?.let { save("", it) }
        assertNull("$isFound at $point", open())
        return died
    }

    @Test
    fun aBoxThatHasNotSeenAFileSendsNothing() =
        phone.use {
            val typed = save("typed", null, chat = GROUP).draft!!
            added(chat = GROUP)

            val start = send(typed.seen, chat = GROUP)

            assertEquals(PictureStart.DraftChanged, start)
            assertTrue(phone.given.isEmpty())
            val now = save("typed", typed, chat = GROUP).draft!!
            assertEquals(1, attachmentsOf(now.files).size)
            send(now.seen, chat = GROUP)
            assertEquals(1, phone.given.size)
        }

    @Test
    fun aBoxThatStillShowsARemovedFileSendsNothing() =
        phone.use {
            val one = added(chat = GROUP)
            added(chat = GROUP)
            val shown = save("typed", open(GROUP), chat = GROUP).draft!!
            remove(one, GROUP)

            assertEquals(PictureStart.DraftChanged, send(shown.seen, chat = GROUP))
        }

    @Test
    fun aTextOnlyBoxDoesNotSendAnSmsAndLeaveTheFileBehind() =
        phone.use {
            val typed = save("typed", null, chat = GROUP).draft!!
            added(chat = GROUP)
            val sms = { seen: Long ->
                runBlocking {
                    phone.world.sender.fromBox(
                        GROUP,
                        listOf(ASHA),
                        1,
                        seen,
                        drafts.boxRead(),
                        phone.world.sender.leaves(),
                    )
                }
            }

            assertEquals(SendStart.DraftChanged, sms(typed.seen))
            // One that has seen it is told to send it with the file.
            assertEquals(SendStart.HasAttachments, sms(open(GROUP)!!.seen))
            assertEquals("typed", phone.draftRow()?.body)
        }

    @Test
    fun aBoxThatClearedItsTextDoesNotLetAnotherSendTheFilesUnseen() =
        phone.use {
            val old = save("typed", null, chat = GROUP).draft!!
            val other = open(GROUP)
            added(chat = GROUP)
            save("", other, chat = GROUP)

            assertEquals(PictureStart.DraftChanged, send(old.seen, chat = GROUP))
        }

    // What a box sent does not come back by a save it read before the tap.
    @Test
    fun aLateSaveDoesNotBringSentTextBack() =
        phone.use {
            added(chat = GROUP)
            val shown = save("typed", open(GROUP), chat = GROUP).draft!!
            val late = drafts.boxRead()
            send(shown.seen, chat = GROUP)

            val box = BoxText(GROUP, listOf(ASHA), "typed", shown.seen)
            val answer = runBlocking { drafts.save(box, late) }

            assertEquals(SaveEnd.OVERTAKEN, answer.end)
            assertNull(phone.draftRow())
        }

    @Test
    fun aBoxThatShowedNoTextClearsNone() =
        phone.use {
            added(chat = GROUP)
            val first = open(GROUP)
            val second = open(GROUP)
            save("", first, chat = GROUP)

            assertEquals(SaveEnd.SAVED, save("typed by the second", second, chat = GROUP).end)
        }
}
