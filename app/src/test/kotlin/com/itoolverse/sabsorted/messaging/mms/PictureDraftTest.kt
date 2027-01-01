package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.BoxText
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.SaveEnd
import com.itoolverse.sabsorted.messaging.send.ShownDraft
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import com.itoolverse.sabsorted.messaging.send.boxRead
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val THEIRS = "made up elsewhere"

/** The drafts with files: boxes, sends, undo, keys that change and drafts of other apps together. */
class PictureDraftTest {
    private val phone = PictureWorld()
    private val drafts get() = phone.world.sender.drafts

    private fun open(chat: String = GROUP) = runBlocking { drafts.open(chat) }

    private fun save(
        body: String,
        shown: ShownDraft?,
        chat: String = GROUP,
        isForSend: Boolean = false,
    ) = runBlocking {
        val box =
            BoxText(
                chat,
                listOf(ASHA, RAVI),
                body,
                seen = shown?.seen ?: 0,
                fromStore = shown?.fromStore,
                isForSend = isForSend,
            )
        drafts.save(box, drafts.boxRead())
    }

    private fun attach(chat: String = GROUP) = (phone.attach(chat = chat) as AttachEnd.Added).file

    private fun filesOfDraft(chat: String = GROUP) =
        attachmentsOf(phone.draftRow(chat)?.attachmentFiles).map { it.file }

    @Test
    fun aSaveOfABoxThatDoesNotShowTheFilesKeepsThem() =
        phone.use {
            val before = save("typed", null).draft
            val file = attach()

            save("typed more", before)

            assertEquals(listOf(file), filesOfDraft())
            assertEquals("typed more", phone.draftRow()?.body)
        }

    @Test
    fun twoBoxesAndFilesAttachedInBetween() =
        phone.use {
            val first = save("typed", null).draft
            val second = open()
            val one = attach()
            save("typed by the second", second)
            val two = attach()

            val answer = save("typed by the first", first)

            assertEquals(listOf(one, two), filesOfDraft())
            assertEquals(filesOfDraft(), attachmentsOf(answer.draft?.files).map { it.file })
        }

    @Test
    fun anEmptiedTextWithFilesStaysADraftAndAnotherBoxDoesNotBringTheTextBack() =
        phone.use {
            val first = save("typed", null).draft
            val other = open()
            val file = attach()

            val cleared = save("", first)

            assertEquals(SaveEnd.SAVED, cleared.end)
            assertEquals("", phone.draftRow()?.body)
            assertEquals(listOf(file), filesOfDraft())
            assertEquals(listOf(file), attachmentsOf(cleared.draft?.files).map { it.file })
            assertEquals(SaveEnd.OUTDATED, save("typed", other).end)
            assertEquals("", phone.draftRow()?.body)
            assertEquals(listOf(file), filesOfDraft())
            // The box that cleared goes on.
            assertEquals(SaveEnd.SAVED, save("next", cleared.draft).end)
        }

    @Test
    fun undoGivesBackTextAndFilesBeforeANewerDraft() =
        phone.use {
            phone.choices = PictureChoices(undoMs = 5_000)
            val old = attach()
            save("first", open())
            val waiting = phone.send() as PictureStart.Waiting
            val newer = save("second", null).draft
            val new = attach()

            assertTrue(runBlocking { phone.sender.undo(waiting.sendId) })

            assertEquals("first\nsecond", phone.draftRow()?.body)
            assertEquals(listOf(old, new), filesOfDraft())
            // The box that has not seen it does not write over it.
            save("second, more", newer)
            assertEquals("first\nsecond, more", phone.draftRow()?.body)
            assertEquals(listOf(old, new), filesOfDraft())
        }

    @Test
    fun undoLeavesAMessageNotSentWhereTheNotesCannotBeSettled() =
        phone.use {
            phone.choices = PictureChoices(undoMs = 5_000)
            attach()
            save("first", open())
            val waiting = phone.send() as PictureStart.Waiting
            // Shared while it waits, and noted as on its way only.
            phone.world.failsFilesAfter = 1
            runBlocking { drafts.appendFromOutside(GROUP, listOf(ASHA, RAVI), "shared", "made-up hand-in") }
            phone.world.failsFiles = true

            val isBack = runBlocking { phone.sender.undo(waiting.sendId) }

            assertEquals(false, isBack)
            assertEquals(listOf(SendState.FAILED), phone.sends().map { it.state })
            assertEquals("shared", phone.draftRow()?.body)
        }

    @Test
    fun aBoxThatHasNotSeenWhatCameBackSendsNothing() =
        phone.use {
            phone.choices = PictureChoices(undoMs = 5_000)
            attach()
            save("first", open())
            val waiting = phone.send() as PictureStart.Waiting
            val stale = save("second", null)
            runBlocking { phone.sender.undo(waiting.sendId) }

            val start = phone.send(seen = stale.seen)

            assertEquals(PictureStart.DraftChanged.toString(), start.toString())
            assertEquals(emptyList<Any>(), phone.given)
        }

    @Test
    fun aSentCopyOfAnotherAppsDraftIsRemovedThere() =
        phone.use {
            phone.world.store.leaveDraft(ASHA, THEIRS, 5_000)
            val shown = open(ASHA)
            attach(ASHA)
            val saved = save(THEIRS, shown, chat = ASHA, isForSend = true)
            assertEquals(1, attachmentsOf(saved.draft?.files).size)

            phone.send(ASHA, chat = ASHA)
            phone.answer(0, RESULT_ACCEPTED)

            val left =
                phone.world.store.rows.values
                    .filter { it.box == MessageBox.DRAFT }
            assertEquals(emptyList<Any>(), left)
            assertNull(open(ASHA))
        }

    @Test
    fun aDraftThatMovesToANewKeyKeepsItsFiles() =
        phone.use {
            val file = attach()
            save("", open())
            phone.world.keyRule = { "new" }

            val moved = open("new,new")

            assertEquals(listOf(file), attachmentsOf(moved?.files).map { it.file })
            assertNull(phone.draftRow())
            phone.recover()
            assertTrue(file in phone.fileNames())
        }

    @Test
    fun aStartKeepsTheFilesOfADraftBesideOneThatIsOnlyNoted() =
        phone.use {
            phone.world.store.leaveDraft(ASHA, THEIRS, 5_000)
            save(THEIRS, open(ASHA), chat = ASHA, isForSend = true)
            save("", open(ASHA), chat = ASHA)
            val file = attach()

            phone.restart()

            assertTrue(file in phone.fileNames())
            assertEquals(listOf(file), filesOfDraft())
        }

    @Test
    fun theSimOfAPictureMessageIsRememberedForTheChat() =
        phone.use {
            phone.own = mapOf(1 to ME, 2 to ME)
            attach()

            phone.send(subId = 2)

            assertEquals(SimAnswer.Use(2), runBlocking { phone.world.sender.simFor(GROUP) })
        }
}
