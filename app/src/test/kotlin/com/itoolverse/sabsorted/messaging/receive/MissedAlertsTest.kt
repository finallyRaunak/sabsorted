package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.settings.ClockStep
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val DAY = 24 * HOUR_MS
private const val OTHER_APP = "com.android.phone"

/** One test for each condition of the check, and for what it does with the matches. */
class MissedAlertsTest {
    private val world = CheckWorld()

    private fun tag(ref: MessageRef) = "${ref.kind}:${ref.id}:${world.store.android.number(ref.kind, ref.id, "date")}"

    private fun isSeen(ref: MessageRef) = world.store.isSeen(ref)

    private fun trusted() = world.set { copy(isSmsCreatorTrusted = true) }

    @Test
    fun aSavedMessageNeverAlertedRingsOnce() {
        val ref = world.sms(at = NOW - 5_000)

        world.missed()
        world.missed()

        assertEquals(listOf("SMS:${ref.id}:${NOW - 5_000}"), world.alerts.sounds)
        assertEquals(1, world.alerts.missed.size)
        assertTrue(isSeen(ref))
    }

    @Test
    fun whatWasAlertedOrReadIsLeftAlone() {
        world.sms(seen = 1)
        world.sms(read = 1)

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun anotherAppsIsMarkedSeenWithoutAnAlert() {
        trusted()
        val ref = world.sms(creator = OTHER_APP)

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
        assertTrue(isSeen(ref))
        assertEquals(0L, world.store.android.number(MessageKind.SMS, ref.id, "read"))
    }

    @Test
    fun aCreatorNotKnownToWorkSilencesNothing() {
        val unknown = world.sms(creator = OTHER_APP)
        world.missed()
        world.set { copy(isSmsCreatorTrusted = false) }
        val untrusted = world.sms(creator = OTHER_APP)
        world.missed()

        assertEquals(listOf(tag(unknown), tag(untrusted)), world.alerted)
    }

    @Test
    fun fromBeforeTheFloorIsMarkedSeen() {
        world.floor.value = NOW - HOUR_MS
        val before = world.sms(at = NOW - HOUR_MS - 1)
        val at = world.sms(at = NOW - HOUR_MS)

        world.missed()

        assertEquals(listOf(tag(at)), world.alerted)
        assertTrue(isSeen(before))
    }

    @Test
    fun olderThanADayIsMarkedSeenAndADateInTheFutureStillCounts() {
        val old = world.sms(at = NOW - DAY - 1)
        val future = world.sms(at = NOW + 3 * HOUR_MS)

        world.missed()

        assertEquals(listOf(tag(future)), world.alerted)
        assertTrue(isSeen(old))
    }

    @Test
    fun aRecentSentTimeCountsWithTheClockBehind() {
        world.floor.value = NOW - HOUR_MS
        val ref = world.sms(at = NOW - 40 * HOUR_MS, sentAt = NOW - 1_000)

        world.missed()

        assertEquals(listOf(tag(ref)), world.alerted)
    }

    @Test
    fun theFloorIsCutToTheSecondForAPictureMessage() {
        world.floor.value = NOW - 1_000 + 500
        val ref = world.mms(at = NOW - 1_000 + 700)

        world.missed()

        assertEquals(listOf("MMS:${ref.id}:${NOW - 1_000}"), world.alerted)
    }

    @Test
    fun savedSinceTheClockWentBackRingsWithoutASentTime() {
        world.floor.value = NOW - HOUR_MS
        val before = world.sms(at = NOW - 50 * HOUR_MS, sentAt = 0)
        val since = world.sms(at = NOW - 50 * HOUR_MS, sentAt = 0)
        world.set { copy(clockStep = ClockStep(NOW - 50 * HOUR_MS, NOW - 10 * HOUR_MS, 0, 1, before.id, 0)) }

        world.missed()

        assertEquals(listOf(tag(since)), world.alerted)
        assertTrue(isSeen(before))
    }

    @Test
    fun aMessageInHandIsNeitherAlertedNorMarked() {
        trusted()
        val ours = world.sms()
        val theirs = world.sms(creator = OTHER_APP)
        listOf(ours, theirs).forEach { world.inHand.take().savedAs(it) }

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
        assertFalse(isSeen(ours) || isSeen(theirs))
    }

    @Test
    fun withADeliveryNotYetSavedNothingIsSilenced() {
        trusted()
        val theirs = world.sms(creator = OTHER_APP)
        val held = world.heldSms()
        world.inHand.take()

        world.missed()

        assertFalse(isSeen(theirs))
        assertEquals(emptyList<String>(), world.alerted)
        assertFalse(
            world.held
                .list()
                .single { it.id == held }
                .isAlerted,
        )
    }

    @Test
    fun oneSettledWhileTheCheckLooksIsNotAlertedAgain() {
        val ref = world.sms()
        var reads = 0
        // Between the two reads another path alerts it and lets go of it.
        world.store.onCall = { if (it == "unseen" && ++reads == 3) world.store.setSeen(ref, NOW - 1_000, true) }

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun sixMakeOneSummaryAndCodesAlertOnTheirOwnOldestFirst() {
        val plain = (1..4).map { world.sms(body = "hello $it", at = NOW - 10_000 + it) }
        val newer = world.sms(body = OTP, at = NOW - 100)
        val older = world.sms(body = OTP.replace("123456", "654321"), at = NOW - 200)

        world.missed()

        assertEquals(listOf(tag(older), tag(newer)), world.alerted)
        assertEquals(plain.map(::tag), world.alerts.counted.map { it.tag })
        assertTrue((plain + newer + older).all(::isSeen))
    }

    @Test
    fun fiveAlertEachOnTheirOwnOldestFirst() {
        val refs = (1..5).map { world.sms(body = "hello $it", at = NOW - 10_000 - it) }

        world.missed()

        assertEquals(refs.reversed().map(::tag), world.alerted)
        assertEquals(0, world.alerts.counted.size)
    }

    @Test
    fun alertsNotAllowedLeaveItUnseenForNextTime() {
        world.alerts.end = AlertEnd.NOT_ALLOWED
        val ref = world.sms()

        world.missed()
        world.missed()

        assertFalse(isSeen(ref))
        assertEquals(2, world.alerted.size)
    }

    @Test
    fun aBlockedSenderIsHeldBackAndMarked() {
        val blocked = AlertState().senderKeyOf(SENDER, null, world.numberFormatter())!!
        world.state.state = AlertState(blocked = setOf(blocked))
        val ref = world.sms()

        world.missed()

        assertEquals(listOf(AlertWay.HOLD_BACK), world.alerts.posted.map { it.way })
        assertTrue(isSeen(ref))
    }

    @Test
    fun oneAlreadySortedIntoSpamIsSilentButNotACode() {
        val junk = world.sms(body = "win a prize", at = NOW - 200)
        val code = world.sms(body = OTP, at = NOW - 100)
        world.spam.addAll(listOf(junk, code))

        world.missed()

        assertEquals(listOf(AlertWay.SILENT, AlertWay.SOUND), world.alerts.posted.map { it.way })
    }

    @Test
    fun aLookUpOfSpamThatFailsStillAlerts() {
        world.isSpamUnknown = true
        val ref = world.sms()

        world.missed()

        assertEquals(listOf(tag(ref)), world.alerted)
        assertFalse(world.inHand.holds(ref))
    }

    @Test
    fun withoutTheRoleNothingIsDone() {
        val ref = world.sms()
        world.ready = false

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
        world.ready = true
        assertFalse(isSeen(ref))
    }

    @Test
    fun aStoreThatFailsForOneKindDoesNotHideTheOther() {
        world.sms()
        val picture = world.mms(at = NOW - 2_000)
        world.store.android.failsSmsQueries = true

        world.missed()

        assertEquals(listOf("MMS:${picture.id}:${NOW - 2_000}"), world.alerted)
    }

    @Test
    fun aMissedGroupMessageAlertsUnderTheKeyOfTheWholeChat() {
        val picture = world.mms(at = NOW - 2_000)
        val parties =
            listOf(
                Party(PartyRole.FROM, "+915550000001"),
                Party(PartyRole.TO, "+915550000002"),
                Party(PartyRole.TO, "+915550000003"),
            )
        world.stored += storedMms(id = picture.id, parties = parties, dateMs = (NOW - 2_000) / 1_000 * 1_000)

        world.missed()

        assertEquals(
            true,
            isGroupChat(
                world.alerts.posted
                    .single()
                    .chatKey
                    .orEmpty(),
            ),
        )
    }

    @Test
    fun aMissedPictureMessageWhosePeopleCannotBeReadHasNoChatKey() {
        world.mms(at = NOW - 2_000)

        world.missed()

        assertEquals(
            null,
            world.alerts.posted
                .single()
                .chatKey,
        )
    }

    @Test
    fun noSmsWaitsForWhatIsReadOfAPictureMessage() {
        world.mms(at = NOW - 2_000)
        world.sms(body = OTP, at = NOW - 1_000)
        val postedAtTheRead = mutableListOf<Int>()
        world.whileReading = { postedAtTheRead.add(world.alerts.posted.size) }

        world.missed()

        assertEquals(listOf(1), postedAtTheRead)
        assertEquals(2, world.alerts.sounds.size)
    }

    // The people are read once for all of them, and only the code is posted before that.
    @Test
    fun countedPictureMessagesAreReadOnceAndTheCodeIsNotCounted() {
        repeat(6) { world.mms(at = NOW - 10_000 + it * 1_000) }
        world.sms(body = OTP, at = NOW - 1_000)
        val postedAtTheRead = mutableListOf<Int>()
        world.whileReading = { postedAtTheRead.add(world.alerts.posted.size) }

        world.missed()

        assertEquals(listOf(1), postedAtTheRead)
        assertEquals(6, world.alerts.counted.size)
        assertEquals(1, world.alerts.sounds.size)
    }

    @Test
    fun thePostCarriesTheMarkOfItsRowOfThisDate() {
        val marked = world.sms(at = NOW - 2_000)
        val reused = world.sms(at = NOW - 1_000)
        world.marks[marked to NOW - 2_000] = SortedAs(isScam = true)
        world.marks[reused to NOW - 9_000] = SortedAs(isSpam = true, isScam = true)

        world.missed()

        assertEquals(listOf(AlertMark.POSSIBLE_SCAM, AlertMark.NONE), world.alerts.posted.map { it.mark })
        assertEquals(listOf(AlertWay.SOUND, AlertWay.SOUND), world.alerts.posted.map { it.way })
    }

    @Test
    fun twoCopiesOfOneDeliveryGetOneAlertAndBothAreMarked() {
        val first = world.sms(at = NOW - 5_000, sentAt = NOW - 9_000)
        val second = world.sms(at = NOW - 4_000, sentAt = NOW - 9_000)

        world.missed()

        assertEquals(listOf(tag(first)), world.alerts.sounds)
        assertTrue(isSeen(first) && isSeen(second))
    }

    @Test
    fun copiesStayUnseenWhileNoAlertOfTheirsShows() {
        val first = world.sms(at = NOW - 5_000, sentAt = NOW - 9_000)
        val second = world.sms(at = NOW - 4_000, sentAt = NOW - 9_000)
        world.alerts.end = AlertEnd.NOT_ALLOWED

        world.missed()

        assertFalse(isSeen(first) || isSeen(second))
        assertFalse(world.inHand.holds(second))
    }

    @Test
    fun aCheckThatCouldNotFinishSaysSo() {
        world.sms()
        assertTrue(world.missed())

        world.store.android.failsSmsQueries = true
        assertFalse(world.missed())

        world.store.android.failsSmsQueries = false
        world.inHand.take()
        assertFalse(world.missed())
    }

    @Test
    fun aDownloadedPictureMessageAlertsAsAMessage() {
        world.mms(NOW - 1_000)

        world.missed()

        val alert = world.alerts.posted.single()
        assertEquals(AlertContent.TEXT to null, alert.content to alert.body)
    }

    @Test
    fun atATrueFirstTimeWithNoFloorYetAnotherAppsMessagesStayUntouched() {
        world.isTrueFirstTime = true
        val theirs = world.sms(creator = OTHER_APP)
        val ours = world.sms()

        assertFalse(world.missed())

        assertEquals(listOf(tag(ours)), world.alerted)
        assertFalse(isSeen(theirs))
    }

    @Test
    fun aPictureMessageThatIsNotDownloadedAlertsAsWaiting() {
        world.store.android.addMms(
            "date" to (NOW - 1_000) / 1_000,
            "creator" to OWN_PACKAGE,
            "m_type" to 130,
            from = SENDER,
        )

        world.missed()

        assertEquals(
            AlertContent.PICTURE_WAITING,
            world.alerts.posted
                .single()
                .content,
        )
    }

    @Test
    fun aCheckWithAPostThatThrowsIsNotWhole() {
        world.sms(at = NOW - 5_000)
        world.alerts.throwNext = 1

        assertFalse(world.missed())
        assertTrue(world.missed())
    }

    // The row does not know the code yet, and the quick check does: never marked.
    @Test
    fun aCodeGetsNoMarkWhateverTheRowSays() {
        val ref = world.sms(body = OTP, at = NOW - 5_000)
        world.marks[ref to NOW - 5_000] = SortedAs(isScam = true)

        world.missed()

        assertEquals(listOf(AlertMark.NONE), world.alerts.posted.map { it.mark })
    }
}
