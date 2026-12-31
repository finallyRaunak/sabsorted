package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.concurrent.thread

/** What a start does with the picture messages that were being received. */
class DownloadStartTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private fun minutes(of: Int) {
        world.now += of * MINUTE
        world.port.elapsed += of * MINUTE
    }

    private fun everything() =
        listOf(
            world.android.query("SELECT _id, msg_box, m_type, tr_id FROM pdu ORDER BY _id").map {
                listOf(it.number("_id"), it.number("msg_box"), it.number("m_type"), it.text("tr_id"))
            },
            world.rows(),
            world.fileNames(),
        )

    private fun calls() = world.port.fetches.size to world.port.answers.size

    @Test
    fun aNoticeWithNoOperationIsAskedForOnce() {
        world.notice()

        world.recover()
        val after = everything()
        world.recover()

        assertEquals(1 to 0, calls())
        assertEquals(after, everything())
    }

    @Test
    fun aNoticeThatWasHeldIsAskedForOnceItIsInTheStore() {
        val notices = Notices({ world.pictures }, { error("not asked") })
        notices.insert(HeldMessage.Notice(LAB_NOTICE, isReadable = true, subId = 1, arrivedAtMs = world.now))

        world.recover()

        assertEquals(1 to 0, calls())
    }

    @Test
    fun aLostResultIsAskedForAgain() {
        world.notice()
        world.recover()
        world.restart()
        minutes(11)

        world.recover()
        world.recover()

        assertEquals(DownloadState.MMS_DOWNLOADING, world.row().state)
        assertEquals(2 to 0, calls())
    }

    @Test
    fun anAnswerThatWaitsIsSentOnce() {
        world.notice()
        world.recover()
        world.answer(textMessage("Hello"))
        world.restart()
        minutes(60)

        world.recover()
        world.recover()

        assertEquals(1 to 2, calls())
    }

    @Test
    fun withoutTheRoleNothingIsTouched() {
        world.notice()
        world.recover()
        world.files.write(
            world.port.fetches
                .single()
                .file,
            textMessage("Hello"),
        )
        world.notice("T2", "$PLACE/2")
        world.restart()
        minutes(60)
        world.phone.ready = false
        val before = everything()

        world.recover()

        assertEquals(before, everything())
        assertEquals(1 to 0, calls())
    }

    @Test
    fun messagesAndDraftsOfAnotherAppAreNotTouched() {
        world.android.creator = "invalid.other.app"
        world.android.addMms("tr_id" to "theirs-1", "msg_box" to 3)
        world.android.addMms("tr_id" to "theirs-2", from = ASHA)
        world.android.creator = "com.itoolverse.sabsorted"
        world.notice()
        val theirs = theirRows()

        world.recover()
        world.answer(textMessage("Hello"))
        world.recover()

        assertEquals(theirs, theirRows())
    }

    private fun theirRows() =
        world.android.query("SELECT * FROM pdu WHERE tr_id LIKE 'theirs%' ORDER BY _id").map {
            listOf(it.number("_id"), it.number("msg_box"), it.number("seen"), it.number("thread_id"))
        }

    @Test
    fun sendersThatCannotBeGivenStopNothingElse() {
        world.notice()
        world.failsSenders = true

        world.recover()

        assertEquals(1 to 0, calls())
    }

    @Test
    fun aResultThatArrivesWhileItRunsIsUsedOnce() {
        world.notice()
        world.recover()
        val call = world.port.fetches.single()
        world.restart()
        var result: Thread? = null
        world.meanwhile = {
            world.meanwhile = {}
            result = thread { world.answer(textMessage("Hello"), call) }
        }

        world.recover()
        result!!.join()
        world.meanwhile = {}

        world.assertDone()
    }
}
