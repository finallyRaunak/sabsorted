package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.concurrent.thread

private const val OTHER_CHAT = "made-up other chat"

/** What a start does with the picture messages that were being sent. */
class PictureStartTest {
    private val phone = PictureWorld()

    @After
    fun close() = phone.close()

    /** A message that waits for its undo time. */
    private fun waiting(chat: String = GROUP) {
        phone.choices = PictureChoices(undoMs = 5_000)
        phone.draft("made up words", chat)
        phone.attach(chat = chat)
        phone.send(chat = chat)
    }

    private fun stored() =
        phone.android.query("SELECT _id, msg_box, m_type, tr_id FROM pdu ORDER BY _id").map {
            listOf(it.number("_id"), it.number("msg_box"), it.number("m_type"), it.text("tr_id"))
        }

    private fun everything() = listOf(stored(), phone.sends(), phone.fileNames(), phone.draftRow())

    private fun states() = phone.sends().associate { it.chatKey to it.state }

    @Test
    fun withoutTheRoleNothingInTheStoreOrOfTheFilesIsTouched() {
        waiting()
        phone.restart(recovers = false)
        phone.world.store.hasAccess = false
        val rows = stored()
        val files = phone.fileNames()

        phone.recover()

        assertEquals(rows, stored())
        assertEquals(files, phone.fileNames())
        // The one change the contract asks for: what waited for its undo time is not sent.
        assertEquals(SendState.FAILED, phone.state())
    }

    @Test
    fun aSecondRunChangesNothingMore() {
        waiting()
        waiting(OTHER_CHAT)
        phone.world.fire()
        phone.answer(0, RESULT_ACCEPTED)
        phone.restart()
        val after = everything()

        phone.recover()

        assertEquals(after, everything())
    }

    @Test
    fun rowsOfAnotherAppAreNotTouched() {
        phone.android.creator = "invalid.other.app"
        phone.android.addMms("tr_id" to "theirs-1", "msg_box" to 3, "m_type" to 128)
        phone.android.addMms("tr_id" to "theirs-2", "msg_box" to 5, "m_type" to 128)
        phone.android.addMms("tr_id" to "theirs-3", from = ASHA)
        phone.android.creator = "com.itoolverse.sabsorted"
        waiting()
        val theirs = stored().filter { "${it.last()}".startsWith("theirs") }

        phone.restart()

        assertEquals(theirs, stored().filter { "${it.last()}".startsWith("theirs") })
    }

    @Test
    fun oneThatThrowsKeepsNoOtherFromBeingSettled() {
        waiting()
        waiting(OTHER_CHAT)
        phone.restart(recovers = false)
        phone.throwsFor = phone.sends().first { it.chatKey == GROUP }.transactionId

        phone.recover()

        assertEquals(SendState.FAILED, states()[OTHER_CHAT])
        phone.throwsFor = null
        phone.recover()
        assertEquals(SendState.FAILED, states()[GROUP])
    }

    @Test
    fun anOutboxRowThatThrowsKeepsNoOtherInTheOutbox() {
        phone.android.addMms("tr_id" to "stuck-1", "msg_box" to 4, "m_type" to 128)
        phone.android.addMms("tr_id" to "stuck-2", "msg_box" to 4, "m_type" to 128)
        phone.throwsFor = "stuck-1"

        phone.recover()

        assertEquals(listOf(4L, 5L), phone.boxes())
    }

    @Test
    fun anOutboxThatCannotBeReadKeepsNoFileFromBeingSwept() {
        phone.files.write("a-orphan", byteArrayOf(1))
        phone.throwsOnOutbox = true

        phone.recover()

        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun aResultThatArrivesWhileItRunsIsNotLost() {
        waiting()
        phone.world.fire()
        phone.restart(recovers = false)
        var result: Thread? = null
        phone.world.meanwhile = {
            phone.world.meanwhile = {}
            result = thread { phone.answer(0, RESULT_ACCEPTED) }
        }

        phone.recover()
        result!!.join()

        assertEquals(SendState.SENT, phone.state())
        assertEquals(listOf(2L), phone.boxes())
    }

    @Test
    fun neitherRecoveryKeepsTheOtherFromRunningAndTheSendsComeFirst() =
        runBlocking {
            val ran = mutableListOf<String>()
            val downloads =
                object : Pictures {
                    override suspend fun recover() {
                        ran += "downloads"
                    }

                    override suspend fun fetch(
                        notice: MessageRef,
                        byPerson: Boolean,
                    ) = Unit
                }

            AllPictures({ ran += "sends" }, downloads).recover()
            AllPictures({ error("made up failure") }, downloads).recover()

            assertEquals(listOf("sends", "downloads", "downloads"), ran)
        }
}
