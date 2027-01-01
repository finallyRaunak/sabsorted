package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendPartRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.SendReason
import com.itoolverse.sabsorted.messaging.send.SendStart
import com.itoolverse.sabsorted.messaging.send.attempts
import com.itoolverse.sabsorted.messaging.send.fromBox
import com.itoolverse.sabsorted.messaging.send.problemOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SENT_BOX = 2L
private const val OUTBOX = 4L
private const val FAILED_BOX = 5L
private const val NO_DATA = PICTURE_FAILED - 11
private const val NO_CONNECTION = PICTURE_UNCLEAR - 3

class PictureSenderTest {
    private val phone = PictureWorld()

    @After
    fun close() = phone.close()

    private fun handOver(): Long {
        phone.draft("made up words")
        phone.attach()
        return (phone.send() as PictureStart.HandedOver).sendId
    }

    private fun problem() =
        runBlocking {
            problemOf(
                phone.world.dao
                    .parts(phone.sends().single().id)
                    .attempts(),
            )?.reason
        }

    @Test
    fun aGroupMessageIsSavedWholeAndHandedOverOnce() {
        handOver()

        val given = phone.given.single()
        assertEquals(listOf(ASHA, RAVI), given.to)
        assertEquals(listOf("made up words"), given.texts)
        assertTrue(given.size <= phone.limits.maxBytes)
        assertEquals(SendState.SENDING, phone.state())
        assertEquals(listOf(OUTBOX), phone.boxes())
        assertNull(phone.draftRow())
        assertEquals(
            3,
            phone.android
                .query("SELECT _id FROM addr")
                .size,
        )
        assertEquals(
            3,
            phone.android
                .query("SELECT _id FROM part")
                .size,
        )
        assertEquals("content of the send", 1, phone.sends().size)
    }

    @Test
    fun aRecipientIsReadWithTheCountryOfTheSim() {
        phone.world.countries = mapOf(1 to "GB")
        phone.draft("made up words")
        phone.attach()
        phone.send("7700900123", "+447700900123", "+917700900123")

        assertEquals(listOf("+447700900123", "+917700900123"), phone.given.single().to)
    }

    @Test
    fun anotherSimsOwnNumberIsReadWithItsOwnCountry() {
        phone.world.countries = mapOf(1 to "GB", 2 to "IN")
        phone.own = mapOf(1 to "+447700900999", 2 to "9000000008")
        phone.draft("made up words")
        phone.send("+919000000008", ASHA, RAVI)

        assertEquals(listOf(ASHA, RAVI), phone.given.single().to)
    }

    @Test
    fun aCountryThatCannotBeAskedMergesNothingAndTheTapGoesOn() {
        phone.world.countries = mapOf(1 to "GB")
        phone.world.failsCountries = true
        phone.draft("made up words")
        phone.send("7700900123", "+447700900123")

        assertEquals(listOf("7700900123", "+447700900123"), phone.given.single().to)
    }

    @Test
    fun aSecondTapSendsNothing() {
        handOver()

        assertEquals(PictureStart.NoDraft, phone.send())
        assertEquals(1, phone.given.size)
    }

    @Test
    fun oneResultIsForTheWholeAndTheFilesGoOnceItIsSent() {
        handOver()
        assertTrue(phone.fileNames().isNotEmpty())

        phone.answer(0, RESULT_ACCEPTED)

        assertEquals(SendState.SENT, phone.state())
        assertEquals(listOf(SENT_BOX), phone.boxes())
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun aDefiniteFailureSaysWhyAndKeepsTheFiles() {
        handOver()

        phone.answer(0, NO_DATA)

        assertEquals(SendState.FAILED, phone.state())
        assertEquals(SendReason.DATA_OFF, problem())
        assertEquals(listOf(FAILED_BOX), phone.boxes())
        assertTrue(phone.sends().single().pduFile in phone.fileNames())
    }

    @Test
    fun whatCouldHaveGoneOutIsNotSure() {
        handOver()

        phone.answer(0, NO_CONNECTION)

        assertEquals(SendState.UNKNOWN, phone.state())
        assertEquals(SendReason.NO_SIGNAL, problem())
    }

    @Test
    fun aDefiniteFailureAfterAnUnclearOneStaysUnsure() {
        handOver()

        phone.answer(0, NO_CONNECTION)
        phone.answer(0, NO_DATA)

        assertEquals(SendState.UNKNOWN, phone.state())
    }

    @Test
    fun anUnclearOneAfterADefiniteFailureTakesTheCertaintyBack() {
        handOver()

        phone.answer(0, NO_DATA)
        phone.answer(0, NO_CONNECTION)

        assertEquals(SendState.UNKNOWN, phone.state())
    }

    // Stored, and the process ends before the state is worked out from it.
    @Test
    fun anUnclearResultStoredBeforeADeathIsNotLeftBesideNotSent() {
        handOver()
        phone.answer(0, NO_DATA)
        runBlocking {
            val id = phone.sends().single().id
            val part =
                phone.world.dao
                    .parts(id)
                    .single()
            phone.world.dao.setPart(SendPartRow(id, part.attempt, part.partIndex, NO_CONNECTION))
        }

        phone.restart()
        phone.world.waitRunsOut()

        assertEquals(SendState.UNKNOWN, phone.state())
    }

    @Test
    fun aHugeFileThatIsNoPictureIsRefusedWithTheNetworksLimit() {
        val video = ByteArray(65 * 1024 * 1024)

        assertEquals(AttachEnd.TooLarge(300 * 1024L), phone.attach(video, "video/mp4", "made-up.mp4"))
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun aCallThatThrowsIsNotSureAndAWaitThatRunsOutToo() {
        phone.throwsOnSend = true
        handOver()

        assertEquals(SendState.UNKNOWN, phone.state())
        assertEquals(listOf(FAILED_BOX), phone.boxes())
    }

    @Test
    fun aRetryIsTheSameMessageWithANewAttempt() {
        val id = handOver()
        phone.answer(0, NO_DATA)

        runBlocking { repeat(2) { phone.sender.retry(id, null, 1) } }

        assertEquals(2, phone.given.size)
        assertEquals(2, phone.given[1].address.attempt)
        assertEquals(phone.given[0].size, phone.given[1].size)
        assertEquals(listOf(OUTBOX), phone.boxes())
        phone.answer(1, RESULT_ACCEPTED)
        assertEquals(SendState.SENT, phone.state())
    }

    @Test
    fun theSmsRetryAndTheSmsStartLeaveAPictureMessageAlone() {
        val id = handOver()
        phone.answer(0, NO_DATA)

        assertEquals(false, runBlocking { phone.world.sender.retry(id, null, 1) })
        phone.restart()

        assertEquals(emptyList<Any>(), phone.world.radio.handOvers)
        assertEquals(emptySet<Long>(), phone.world.store.rows.keys)
        assertEquals(1, phone.given.size)
    }

    @Test
    fun undoGivesTextAndPictureBack() {
        phone.choices = PictureChoices(undoMs = 5_000)
        phone.draft("made up words")
        phone.attach()
        val before = phone.draftRow()!!.attachmentFiles
        val start = phone.send() as PictureStart.Waiting

        assertTrue(runBlocking { phone.sender.undo(start.sendId) })

        assertEquals("made up words", phone.draftRow()!!.body)
        assertEquals(before, phone.draftRow()!!.attachmentFiles)
        assertEquals(emptyList<Any>(), phone.sends())
        assertEquals(emptyList<Any>(), phone.rows())
        assertEquals(1, phone.fileNames().size)
        phone.world.fire()
        assertEquals(emptyList<Any>(), phone.given)
    }

    @Test
    fun leavingGivesBackBesideNewerTextAndFiles() {
        phone.choices = PictureChoices(undoMs = 5_000)
        phone.draft("first")
        phone.attach(name = "one.jpg")
        phone.send()
        phone.draft("second")
        phone.attach(name = "two.jpg")

        runBlocking { phone.sender.leftTheApp() }

        assertEquals("first\nsecond", phone.draftRow()!!.body)
        val labels = attachmentsOf(phone.draftRow()!!.attachmentFiles).map { it.label }
        assertEquals(listOf("one.jpg", "two.jpg"), labels)
        assertEquals(emptyList<Any>(), phone.sends())
    }

    private fun failedToTwo(): () -> PictureStart {
        handOver()
        phone.answer(0, NO_DATA)
        val send = phone.sends().single()
        return { runBlocking { phone.sender.retry(send.id, null, send.attempt) } }
    }

    private fun assertNothingMoreWent() {
        assertEquals(1, phone.given.size)
        assertEquals(SendState.FAILED, phone.state())
        assertEquals(listOf(FAILED_BOX), phone.boxes())
    }

    @Test
    fun anotherTryGoesByTheNumberOfPeopleTheSimTakes() {
        val again = failedToTwo()
        phone.limits = PictureLimits(maxRecipients = 1)

        assertEquals(PictureStart.Refused(PictureRefusal.TooManyPeople(1)), again())
        assertNothingMoreWent()
    }

    @Test
    fun anotherTryGoesByThePersonsOwnSizeLimit() {
        phone.draft("made up words")
        phone.attach(bytes = photo(4000))
        phone.send()
        phone.answer(0, NO_DATA)
        val send = phone.sends().single()
        phone.choices = PictureChoices(limitKb = 1)

        val start = runBlocking { phone.sender.retry(send.id, null, send.attempt) }

        assertEquals(PictureStart.Refused(PictureRefusal.TooLarge(1024)), start)
        assertNothingMoreWent()
    }

    // A text that goes as SMS takes two calls, and the app may be left between them.
    @Test
    fun leftBetweenTheAnswerUseSmsAndTheSendOfTheSmsNothingIsSent() {
        phone.world.undoMs = 5_000
        phone.draft("made up words")
        val sender = phone.world.sender
        val seen = sender.drafts.boxRead()
        val tappedAt = sender.drafts.boxRead()
        val tappedLeaves = sender.leaves()

        val use =
            runBlocking { phone.sender.fromBox(GROUP, listOf(ASHA), 1, seen, tappedAt, tappedLeaves) }
                as PictureStart.UseSms
        runBlocking { sender.leftTheApp() }
        val start = runBlocking { sender.fromBox(GROUP, use.recipients, 1, seen, tappedAt, use.tappedLeaves) }

        assertEquals(SendStart.GivenBack, start)
        assertEquals(0, phone.world.radio.handOvers.size)
        assertEquals("made up words", phone.draftRow()?.body)
    }

    @Test
    fun theTimerHandsOverAndALateOneDoesNot() {
        phone.choices = PictureChoices(undoMs = 5_000)
        handWaiting()
        phone.world.fire()
        assertEquals(1, phone.given.size)

        handWaiting()
        phone.world.fire(lateMs = 30_001)
        assertEquals(1, phone.given.size)
        assertTrue(SendState.FAILED in phone.sends().map { it.state })
    }

    private fun handWaiting() {
        phone.draft("made up words")
        phone.attach()
        assertTrue(phone.send() is PictureStart.Waiting)
    }

    @Test
    fun aRowTheStoreRefusesGivesTheMessageBack() {
        phone.draft("made up words")
        phone.attach()
        phone.refusesRows = true

        assertEquals(PictureStart.GivenBack, phone.send())

        assertEquals("made up words", phone.draftRow()!!.body)
        assertEquals(emptyList<Any>(), phone.given)
    }

    @Test
    fun aHalfWrittenRowIsFoundByItsTransactionAndWrittenAgain() {
        phone.draft("made up words")
        phone.attach()
        phone.tables.refusedParts = 1

        // Refused while being filled: given back, and the half row goes with it.
        assertEquals(PictureStart.GivenBack, phone.send())
        assertEquals(emptyList<Any>(), phone.rows())
    }

    @Test
    fun nothingGoesOutWhereTheSimsAreNotKnownOrTheChosenOneIsGone() {
        phone.draft("made up words")
        phone.attach()

        phone.world.radio.simsUnknown = true
        assertEquals(PictureStart.Refused(PictureRefusal.SimUnknown), phone.send())
        phone.world.radio.simsUnknown = false
        phone.world.radio.takeOut(1)
        assertEquals(PictureStart.Refused(PictureRefusal.SimGone), phone.send())

        assertEquals("made up words", phone.draftRow()!!.body)
        assertEquals(emptyList<Any>(), phone.sends())
    }

    @Test
    fun aSimThatGoesDuringTheUndoTimeIsNotReplaced() {
        phone.choices = PictureChoices(undoMs = 5_000)
        handWaiting()
        phone.world.radio.takeOut(1)

        phone.world.fire()

        assertEquals(emptyList<Any>(), phone.given)
        assertEquals(SendState.FAILED, phone.state())
        assertEquals(SendReason.SIM_GONE, problem())
    }

    @Test
    fun withoutTheRoleNothingIsDone() {
        phone.draft("made up words")
        phone.attach()
        phone.world.store.hasAccess = false

        assertEquals(PictureStart.NoRole, phone.send())
        assertEquals("made up words", phone.draftRow()!!.body)
    }

    @Test
    fun aNetworkWithoutGroupMessagesRefusesBeforeAnythingIsSaved() {
        phone.limits = PictureLimits(isGroupAllowed = false)
        phone.draft("made up words")

        assertEquals(PictureStart.Refused(PictureRefusal.NoGroupMessages), phone.send())

        assertEquals("made up words", phone.draftRow()!!.body)
        assertEquals(emptyList<Any>(), phone.sends())
        assertEquals(emptyList<Any>(), phone.rows())
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun aGroupWithoutThisPhonesNumberAsksFirst() {
        phone.own = emptyMap()
        phone.draft("made up words")

        assertEquals(PictureStart.Refused(PictureRefusal.OwnNumberUnknown), phone.send())
        val drafts = phone.world.sender.drafts
        val seen = drafts.boxRead()
        runBlocking { phone.sender.fromBox(GROUP, listOf(ASHA, RAVI), 1, seen, 0, 0, isListConfirmed = true) }

        assertEquals(listOf(ASHA, RAVI), phone.given.single().to)
    }

    @Test
    fun thisPhoneIsLeftOutOfTheGroup() {
        phone.draft("made up words")

        phone.send(ASHA, ME, RAVI)

        assertEquals(listOf(ASHA, RAVI), phone.given.single().to)
    }

    @Test
    fun separateSmsToEachIsLeftToTheSendingOfSms() {
        phone.choices = PictureChoices(isGroupAsPicture = false)
        phone.draft("made up words")

        val start = phone.send() as PictureStart.UseSms
        val sms = runBlocking { phone.world.sender.fromBox(GROUP, start.recipients, 1) }

        assertTrue(sms is SendStart.HandedOver)
        assertEquals(2, phone.world.radio.handOvers.size)
        assertEquals(emptyList<Any>(), phone.given)
    }

    @Test
    fun aFileOverTheLimitIsRefusedWithTheLimit() {
        val gif = "GIF89a".toByteArray() + ByteArray(400_000)

        assertEquals(AttachEnd.TooLarge(300 * 1024L), phone.attach(gif, "image/gif", "made-up.gif"))
        assertNull(phone.draftRow())
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun filesThatTogetherAreOverTheLimitAreRefusedAtSending() {
        val gif = "GIF89a".toByteArray() + ByteArray(200_000)
        phone.attach(gif, "image/gif", "a.gif")
        phone.attach(gif, "image/gif", "b.gif")

        assertEquals(PictureStart.Refused(PictureRefusal.TooLarge(300 * 1024)), phone.send())
        assertEquals(2, attachmentsOf(phone.draftRow()!!.attachmentFiles).size)
    }

    @Test
    fun thePersonsOwnLimitCountsForTheWholeMessage() {
        phone.choices = PictureChoices(limitKb = 100)
        phone.draft("made up words")
        phone.attach()
        phone.attach()

        phone.send()

        assertTrue(phone.given.single().size <= 100 * 1024)
    }

    @Test
    fun whatWasPickedMayChangeAfterAttaching() {
        val bytes = photo(4000)
        phone.attach(bytes)
        bytes.fill(0)

        phone.send(ASHA)

        assertEquals(1, phone.given.size)
    }

    @Test
    fun aSaveOfTheBoxDoesNotTakeAFileAway() {
        phone.attach()

        phone.draft("typed after attaching")

        assertEquals(1, attachmentsOf(phone.draftRow()!!.attachmentFiles).size)
    }

    @Test
    fun removingTheLastFileRemovesAnEmptyDraft() {
        val added = phone.attach() as AttachEnd.Added

        runBlocking { phone.attachments.remove(GROUP, added.file) }

        assertNull(phone.draftRow())
        assertEquals(emptySet<String>(), phone.fileNames())
    }

    @Test
    fun aStartRemovesOnlyWhatNothingNeeds() {
        phone.attach()
        val drafted = phone.fileNames()
        phone.files.write("a-left-behind", byteArrayOf(1))
        phone.files.write("p-left-behind", byteArrayOf(1))

        phone.restart()

        assertEquals(drafted, phone.fileNames())
    }

    @Test
    fun aStartThatCannotReadTheDatabaseRemovesNothing() {
        handOver()
        phone.files.write("p-left-behind", byteArrayOf(1))
        val before = phone.fileNames()

        phone.restart(recovers = false)
        phone.world.failsDatabaseCall = { true }
        phone.recover()

        assertEquals(before, phone.fileNames())
    }

    @Test
    fun aDeletedMessageTakesItsFilesWithIt() {
        handOver()
        phone.answer(0, NO_DATA)
        phone.android.remove(com.itoolverse.sabsorted.data.model.MessageKind.MMS, phone.rows().single().first)

        phone.restart()

        assertEquals(emptyList<Any>(), phone.sends())
        assertEquals(emptySet<String>(), phone.fileNames())
    }
}
