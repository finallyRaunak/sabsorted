package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NO_DATA = PICTURE_FAILED - 11
private const val NO_CONNECTION = PICTURE_UNCLEAR - 3
private const val OUTBOX = 4L
private const val FAILED_BOX = 5L

/** One test for each thing that stands between a picture message and going twice, going wrong or being lost. */
class PictureGuardTest {
    private val phone = PictureWorld()

    @After
    fun close() = phone.close()

    private fun prepare(undoMs: Long = 0) {
        phone.choices = PictureChoices(undoMs = undoMs)
        phone.draft("made up words")
        phone.attach()
    }

    private fun failed(): Long {
        prepare()
        val id = (phone.send() as PictureStart.HandedOver).sendId
        phone.answer(0, NO_DATA)
        return id
    }

    private fun waiting(): Long {
        prepare(undoMs = 5_000)
        return (phone.send() as PictureStart.Waiting).sendId
    }

    private fun retry(
        id: Long,
        seen: Int = 1,
    ) = runBlocking { phone.sender.retry(id, null, seen) }

    private fun assertInTheBox() {
        assertEquals("made up words", phone.draftRow()!!.body)
        assertEquals(emptyList<Any>(), phone.sends())
        assertEquals(emptyList<Any>(), phone.given)
    }

    @Test
    fun nothingIsHandedOverWhenSendingCouldNotBeSaved() {
        val id = failed()
        phone.world.failStatement("INSERT OR ABORT INTO `send_part`", 1)

        retry(id)

        assertEquals(1, phone.given.size)
        assertEquals(SendState.FAILED, phone.state())
    }

    @Test
    fun aSuccessStoredAndNotYetWorkedInStopsAnotherTry() {
        val id = failed()
        phone.onLimits = {
            runBlocking {
                val part =
                    phone.world.dao
                        .parts(id)
                        .single()
                phone.world.dao.setPart(
                    com.itoolverse.sabsorted.data.user
                        .SendPartRow(id, part.attempt, 0, RESULT_ACCEPTED),
                )
            }
        }

        retry(id)

        assertEquals(1, phone.given.size)
    }

    @Test
    fun aStartLeavesASendWhoseUndoTimeRuns() {
        waiting()

        phone.recover()

        assertEquals(SendState.UNDO_WAIT, phone.state())
    }

    @Test
    fun aStartGivesBackASendWhoseEncodedMessageIsLost() {
        var step = 1
        // The first death that leaves the send saved and no row of it written.
        while (!leftWithoutARow(step)) {
            phone.world.dieAt = Int.MAX_VALUE
            step++
            assertTrue("no such place", step < 100)
        }
        // The process is dead: the test goes on in its place.
        phone.world.dieAt = Int.MAX_VALUE
        phone.files.delete(phone.sends().single().pduFile!!)

        phone.restart()

        assertInTheBox()
    }

    private fun leftWithoutARow(step: Int): Boolean {
        phone.restart()
        phone.draftRow()?.let { assertEquals("made up words", it.body) }
        if (phone.draftRow() == null) prepare(undoMs = 5_000)
        phone.world.dieAt = phone.world.points + step
        try {
            phone.send()
        } catch (ignored: Killed) {
            phone.world.dieAt = Int.MAX_VALUE
            val send = phone.sends().singleOrNull()
            return send != null && send.providerId == null && phone.rows().isEmpty()
        }
        return false
    }

    @Test
    fun aDraftChangedWhileThePicturesAreMadeSmallerIsNotSent() {
        prepare()
        phone.codec.onOpen = { phone.draft("changed") }

        assertEquals(PictureStart.NotSaved, phone.send())

        assertEquals("changed", phone.draftRow()!!.body)
        assertEquals(emptyList<Any>(), phone.given)
    }

    @Test
    fun leavingWhileThePicturesAreMadeSmallerGivesBack() {
        prepare(undoMs = 5_000)
        phone.codec.onOpen = { runBlocking { phone.sender.leftTheApp() } }

        assertEquals(PictureStart.GivenBack, phone.send())

        assertInTheBox()
        assertTrue(phone.world.timers.isEmpty())
    }

    @Test
    fun aTimerThatComesBetweenLeavingAndItsWorkSendsNothing() {
        val id = waiting()
        phone.world.radio.elapsed += 5_000

        runBlocking {
            phone.world.sender.lock
                .lock()
            // Both wait for the lock, the timer first, the leaving already counted when it gets it.
            launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { phone.sender.timeUp(id) }
            launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { phone.sender.leftTheApp() }
            phone.world.sender.lock
                .unlock()
        }

        assertInTheBox()
    }

    @Test
    fun anUndoTimeOfAnotherStartOfThePhoneSendsNothing() {
        waiting()
        phone.world.radio.boot++

        phone.world.fire()

        assertEquals(emptyList<Any>(), phone.given)
        assertEquals(SendState.FAILED, phone.state())
    }

    @Test
    fun theEncodedMessageStaysWhileItsSendCannotBeRemoved() {
        val id = waiting()
        val file = phone.sends().single().pduFile!!
        phone.world.failStatement("DELETE FROM send WHERE", 1)

        runBlocking { phone.sender.undo(id) }

        assertTrue(file in phone.fileNames())
    }

    @Test
    fun noSecondRowIsWrittenBesideOneThatCannotBeRemoved() {
        val id = failed()
        phone.android.change("DELETE FROM part WHERE ct='image/jpeg'")
        phone.tables.refusesDeletes = true

        retry(id)

        assertEquals(1, phone.rows().size)
        assertEquals(1, phone.given.size)
    }

    @Test
    fun aRetryForAnAttemptThatIsPastDoesNothing() {
        val id = failed()

        retry(id, seen = 0)

        assertEquals(1, phone.given.size)
    }

    @Test
    fun aRetryOverTheLimitOfTheNetworkIsRefused() {
        val id = failed()
        phone.limits = PictureLimits(maxBytes = 100)

        assertEquals(PictureStart.Refused(PictureRefusal.TooLarge(100)), retry(id))
        assertEquals(1, phone.given.size)
    }

    @Test
    fun aRetryWithResultsNotWorkedInDoesNothing() {
        val id = failed()
        phone.isBehind = true

        retry(id)

        assertEquals(1, phone.given.size)
    }

    @Test
    fun aRowLeftInTheOutboxIsMovedAtAStart() {
        failed()
        phone.android.change("UPDATE pdu SET msg_box=$OUTBOX")

        phone.restart()

        assertEquals(listOf(FAILED_BOX), phone.boxes())
    }

    @Test
    fun aFileInTheMakingIsNotSweptAway() {
        val name = phone.files.newName(ATTACHMENT_PREFIX)
        phone.files.write(name, byteArrayOf(1))

        phone.recover()

        assertEquals(setOf(name), phone.fileNames())
    }

    @Test
    fun withoutTheRoleTheHandOverSendsNothing() {
        waiting()
        phone.hasRole = false

        phone.world.fire()

        assertEquals(emptyList<Any>(), phone.given)
        assertEquals(1, phone.sends().single().attempt)
        assertEquals(emptyList<Any>(), runBlocking { phone.world.dao.parts(phone.sends().single().id) })
    }

    @Test
    fun anEncodedMessageThatIsGoneIsNotHandedOver() {
        waiting()
        phone.files.delete(phone.sends().single().pduFile!!)

        phone.world.fire()

        assertEquals(emptyList<Any>(), phone.given)
        assertEquals(SendState.FAILED, phone.state())
    }

    @Test
    fun whatWasInDoubtStaysSoWhenTheOutboxIsRefused() {
        prepare()
        val id = (phone.send() as PictureStart.HandedOver).sendId
        phone.answer(0, NO_CONNECTION)
        phone.refusesRows = true

        retry(id)

        assertEquals(1, phone.given.size)
        assertEquals(SendState.UNKNOWN, phone.state())
    }

    @Test
    fun theOrientationOfThePhotoGoesToTheDecoder() {
        // A JPEG whose EXIF says a quarter turn, with the mark of the fake codec's size in front of nothing.
        val exif = "Exif\u0000\u0000II*\u0000\u0008\u0000\u0000\u0000\u0001\u0000".toByteArray(Charsets.ISO_8859_1)
        val entry = byteArrayOf(0x12, 0x01, 3, 0, 1, 0, 0, 0, 6, 0, 0, 0)
        val block = exif + entry
        val jpeg =
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0, (block.size + 2).toByte()) +
                block
        phone.attach(jpeg, "image/jpeg", "turned.jpg")

        phone.send(ASHA)

        assertEquals(6, phone.codec.orientations.first())
    }

    @Test
    fun noMoreThanTenFilesAreAttached() {
        repeat(10) { assertTrue(phone.attach() is AttachEnd.Added) }

        assertEquals(AttachEnd.TooMany(10), phone.attach())
        assertEquals(10, phone.fileNames().size)
    }
}
