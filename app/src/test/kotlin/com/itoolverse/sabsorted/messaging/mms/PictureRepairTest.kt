package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NO_DATA = PICTURE_FAILED - 11

/** A send that did not go, whose row is found damaged. */
class PictureRepairTest {
    private fun damaged(phone: PictureWorld): Long {
        phone.draft("made up words")
        phone.attach()
        phone.send()
        phone.answer(0, NO_DATA)
        val row = phone.rows().single().first
        phone.android.change("DELETE FROM part WHERE mid=$row AND ct='image/jpeg'")
        return row
    }

    private fun assertNothingLost(
        phone: PictureWorld,
        where: String,
    ) {
        val send = checkNotNull(phone.sends().singleOrNull()) { "$where: the send is gone" }
        assertTrue("$where: the encoded message is gone", send.pduFile in phone.fileNames())
        attachmentsOf(send.attachmentFiles).forEach {
            assertTrue("$where: the picture is gone", it.file in phone.fileNames())
        }
    }

    private fun tryAgain(phone: PictureWorld): PictureStart {
        val send = phone.sends().single()
        return runBlocking { phone.sender.retry(send.id, null, send.attempt) }
    }

    @Test
    fun aRowThatCannotBeWrittenAnewLosesNothing() =
        PictureWorld().use { phone ->
            damaged(phone)
            phone.tables.refusedMessages = 1
            tryAgain(phone)
            phone.restart()
            phone.restart()

            assertNothingLost(phone, "refused once")
            phone.assertSettled("refused once")
            tryAgain(phone)
            assertEquals(2, phone.given.size)
        }

    @Test
    fun aDeathAtAnyStepOfTheRepairLosesNothing() {
        var step = 1
        while (PictureWorld().use { dieAt(it, step) }) step++
        assertTrue("only $step places to die", step > 5)
    }

    private fun dieAt(
        phone: PictureWorld,
        step: Int,
    ): Boolean {
        damaged(phone)
        phone.world.dieAt = phone.world.points + step
        val isDead =
            try {
                tryAgain(phone)
                false
            } catch (ignored: Killed) {
                true
            }
        phone.restart()
        phone.world.waitRunsOut(LONG_AFTER_MS)
        phone.restart()
        assertNothingLost(phone, "step $step")
        assertTrue("step $step: ${phone.given.size} hand-overs", phone.given.size <= 2)
        val handed = phone.given.size
        tryAgain(phone)
        assertEquals("step $step: no other try", handed + 1, phone.given.size)
        phone.world.waitRunsOut(LONG_AFTER_MS)
        assertNothingLost(phone, "step $step, retried")
        phone.assertSettled("step $step")
        return isDead
    }

    @Test
    fun aPartThatCannotBeReadForAMomentIsNotDamage() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.answer(0, NO_DATA)
            // A mark that a row written anew would not have.
            phone.android.change("UPDATE pdu SET date_sent=7")

            phone.tables.failsPartReads = true
            tryAgain(phone)

            assertEquals(1, phone.android.query("SELECT _id FROM pdu WHERE date_sent=7").size)
            assertEquals(2, phone.given.size)
        }

    @Test
    fun aHalfWrittenDraftWhosePartsCannotBeReadIsWrittenAnew() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.send()
            phone.answer(0, NO_DATA)
            // All its parts are there, and none that is a file can be opened: only the box says it is half done.
            phone.android.change("UPDATE pdu SET msg_box=3, date_sent=7")
            phone.tables.failsPartReads = true
            tryAgain(phone)

            assertEquals(0, phone.android.query("SELECT _id FROM pdu WHERE date_sent=7").size)
            phone.tables.failsPartReads = false
            tryAgain(phone)
            assertEquals(1, phone.given.size - 1)
            assertNothingLost(phone, "half written")
        }

    @Test
    fun aRemoveTapAfterSendLeavesTheFileOfTheSend() =
        PictureWorld().use { phone ->
            phone.choices = PictureChoices(undoMs = 5_000)
            val added = phone.attach() as AttachEnd.Added
            val start = phone.send() as PictureStart.Waiting

            runBlocking { phone.attachments.remove(GROUP, added.file) }

            assertTrue("the file of a waiting send is gone", added.file in phone.fileNames())
            runBlocking { phone.sender.undo(start.sendId) }
            assertEquals(listOf(added.file), attachmentsOf(phone.draftRow()!!.attachmentFiles).map { it.file })
            assertTrue(added.file in phone.fileNames())
        }

    @Test
    fun aSaveOfAnOldScreenBringsBackNoFiles() =
        PictureWorld().use { phone ->
            phone.draft("typed", files = "a-old\timage/jpeg\tx.jpg")

            assertEquals(null, phone.draftRow()!!.attachmentFiles)
        }

    @Test
    fun aFullDiskAtAttachingIsNotAFileThatCannotBeRead() =
        PictureWorld().use { phone ->
            phone.files.isFull = true

            assertEquals(AttachEnd.NotSaved, phone.attach())
            assertEquals(emptySet<String>(), phone.fileNames())
        }

    @Test
    fun flightModeWithoutWifiHandsNothingOverAndSaysWhy() =
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.isCutOff = true

            val start = phone.send()

            assertTrue("$start", start is PictureStart.NotSent)
            assertEquals(emptyList<Any>(), phone.given)
            assertEquals(SendState.FAILED, phone.state())
            assertEquals(com.itoolverse.sabsorted.messaging.send.SendReason.FLIGHT_MODE, phone.problem())
            val id = phone.sends().single().id
            val again = runBlocking { phone.sender.retry(id, null, 1) }
            assertEquals(PictureStart.Refused(PictureRefusal.FlightMode), again)
            phone.isCutOff = false
            runBlocking { phone.sender.retry(id, null, 1) }
            assertEquals(1, phone.given.size)
        }

    @Test
    fun onlyFlightModeWithWifiOffIsCutOff() {
        // Wi-Fi: 0 off, 1 on, 2 on although in flight mode, 3 off for flight mode.
        listOf(0, 3).forEach { assertTrue("$it", isCutOffBy(airplane = 1, wifi = it)) }
        listOf(1, 2).forEach { assertTrue("$it", !isCutOffBy(airplane = 1, wifi = it)) }
        (0..3).forEach { assertTrue("$it", !isCutOffBy(airplane = 0, wifi = it)) }
    }
}
