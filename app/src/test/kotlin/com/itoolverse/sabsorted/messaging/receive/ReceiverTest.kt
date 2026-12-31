package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

private const val DAY = 24 * 60 * 60 * 1_000L

class ReceiverTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val harness by lazy { ReceivingHarness(folder.root) }

    private val blocked = AlertState(blocked = setOf("PHONE_NUMBER:+910000012345"))

    @Test
    fun savedThenAlertedThenSortedAndNothingElseBefore() {
        harness.deliver(sms("See you at six"))

        assertEquals(listOf("lowerTo", "insert", "lowerTo", "isRepeat", "post", "setSeen", "sorted"), harness.events)
        val alert = harness.alerts.posted.single()
        assertEquals("SMS:1:$NOW", alert.key.tag)
        assertEquals(AlertContent.TEXT, alert.content)
        assertEquals(AlertChannel.PEOPLE, alert.channel)
        assertEquals(AlertWay.SOUND, alert.way)
        assertEquals("See you at six", alert.body)
        assertEquals(NOW, alert.listDateMs)
        assertEquals(5L, alert.receivedElapsedMs)
        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
        assertEquals(NOW, harness.floor.now())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aMessageMadeSafeElsewhereGetsTheSameAlertAndLowersTheFloor() {
        val picture =
            SavedMessage(
                Kept.Row(MessageRef(MessageKind.MMS, 4)),
                SENDER,
                body = null,
                subId = 1,
                arrivedAtMs = NOW - 2 * DAY,
                sentAtMs = null,
                content = AlertContent.PICTURE_WAITING,
            )

        harness.receiver.alert(picture, harness.inHand.take())

        val alert = harness.alerts.posted.single()
        assertEquals("MMS:4:${NOW - 2 * DAY}", alert.key.tag)
        assertEquals(AlertChannel.PEOPLE, alert.channel)
        assertEquals(NOW - 2 * DAY, harness.floor.now())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aCodeAlertsOnTheCodesChannel() {
        harness.deliver(sms("Your OTP is 482915. Do not share it.", sender = "XX-HDFCBK-T"))

        val alert = harness.alerts.posted.single()
        assertEquals(AlertChannel.CODES, alert.channel)
        assertTrue(alert.codes!!.isProtected)
    }

    @Test
    fun theHandIsKeptUntilTheAlertIsSettled() {
        harness.alerts.confirms = false

        harness.deliver(sms("hello"))

        assertTrue(harness.inHand.holds(harness.store.smsRef(1)))
        harness.alerts.confirmAll()
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aRefusedInsertHoldsTheMessage() {
        harness.store.refuses = true

        harness.deliver(sms("hello"))

        val file = harness.held.list().single()
        assertEquals("hello", (file.message as HeldMessage.Sms).sms.body)
        assertTrue(file.isAlerted)
        assertEquals(
            AlertKey.Held(file.id),
            harness.alerts.posted
                .single()
                .key,
        )
    }

    @Test
    fun aFullDiskUsesTheReserve() {
        harness.store.refuses = true
        harness.disk.isFull = true

        harness.deliver(sms("hello"))

        val file = harness.held.list().single()
        assertEquals("hello", (file.message as HeldMessage.Sms).sms.body)
        assertTrue(file.isAlerted)
        assertEquals(
            0,
            folder.root
                .resolve("incoming_hold")
                .list()
                .orEmpty()
                .size,
        )
        assertEquals(
            "HELD:${file.id}",
            harness.alerts.posted
                .single()
                .key.tag,
        )
    }

    @Test
    fun withTheReserveFullTheLastCopyIsPostedInNumberedPieces() {
        val small = ReceivingHarness(folder.root, reserveSize = 0)
        small.store.refuses = true
        small.disk.isFull = true
        val text = "a".repeat(999) + "\uD83D\uDE00" + "b".repeat(1_500)

        small.deliver(sms(text))

        val posted = small.alerts.posted
        assertEquals(text, posted.joinToString("") { it.body!! })
        assertTrue(posted.all { it.body!!.length < 1_024 })
        assertFalse(posted.any { it.body!!.last().isHighSurrogate() })
        val keys = posted.map { it.key as AlertKey.LastCopy }
        assertEquals(listOf(1, 2, 3), keys.map { it.piece })
        assertEquals(1, keys.map { it.id }.distinct().size)
        assertTrue(posted.all { it.content == AlertContent.LAST_COPY && it.way == AlertWay.SOUND })
        assertFalse(small.isAnyInHand)
    }

    @Test
    fun aBlockedSendersLastCopyIsSilent() {
        val small = ReceivingHarness(folder.root, reserveSize = 0)
        small.store.refuses = true
        small.disk.isFull = true
        small.state.state = blocked

        small.deliver(sms("hello"))

        assertEquals(
            AlertWay.SILENT,
            small.alerts.posted
                .single()
                .way,
        )
    }

    @Test
    fun aBlockedSenderIsSavedAndHeldBack() {
        harness.state.state = blocked

        harness.deliver(sms("hello"))

        assertEquals(
            AlertWay.HOLD_BACK,
            harness.alerts.posted
                .single()
                .way,
        )
        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
    }

    @Test
    fun aMessageDeliveredTwiceIsKeptTwiceAndAlertedOnce() {
        harness.deliver(sms("hello"))
        harness.deliver(sms("hello"))

        assertEquals(listOf(AlertWay.SOUND, AlertWay.HOLD_BACK), harness.alerts.posted.map { it.way })
    }

    @Test
    fun twoEqualMessagesInOneMillisecondGetTwoRowsTwoTimesAndTwoTags() {
        harness.deliver(sms("hello"))
        harness.clock = NOW - 1
        harness.deliver(sms("hello"))
        harness.clock = NOW
        harness.deliver(sms("hello"))

        assertEquals(
            listOf("SMS:1:$NOW", "SMS:2:${NOW - 1}", "SMS:3:${NOW + 1}"),
            harness.alerts.posted.map { it.key.tag },
        )
    }

    @Test
    fun aMissingMiddlePartSavesTheRestAndKeepsTheRawParts() {
        harness.deliver(delivery("$SENDER|one ", "bad", "$SENDER|three"))

        assertEquals(
            "one three",
            harness.alerts.posted
                .single()
                .body,
        )
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(emptyList<HeldFile>(), harness.held.list())
    }

    @Test
    fun aRefusedMessageWithAMissingPartKeepsTextAndRawParts() {
        harness.store.refuses = true

        harness.deliver(delivery("$SENDER|one ", "bad"))

        val kept = harness.held.list()
        assertEquals(
            "one ",
            kept
                .map { it.message }
                .filterIsInstance<HeldMessage.Sms>()
                .single()
                .sms.body,
        )
        assertEquals(
            2,
            kept
                .map { it.message }
                .filterIsInstance<HeldMessage.RawSms>()
                .single()
                .pdus.size,
        )
        assertTrue(kept.all { it.isAlerted })
        assertEquals(1, harness.alerts.posted.size)
    }

    @Test
    fun noReadablePartIsHeldRawAndSaidToBeUnreadable() {
        harness.deliver(delivery("bad", "bad"))

        val file = harness.held.list().single()
        assertEquals(2, (file.message as HeldMessage.RawSms).pdus.size)
        val alert = harness.alerts.posted.single()
        assertEquals(AlertContent.UNREADABLE, alert.content)
        assertEquals("HELD:${file.id}", alert.key.tag)
        assertNull(alert.body)
        assertFalse("insert" in harness.events)
    }

    @Test
    fun unreadableAndNotKeptIsSaidSo() {
        harness.broken.add("held")

        harness.deliver(delivery("bad"))

        val alert = harness.alerts.posted.single()
        assertEquals(AlertContent.NOT_KEPT_UNREADABLE, alert.content)
        assertTrue(alert.key is AlertKey.LastCopy)
        // Lowered before it was known that nothing could be kept, which only widens what is looked at.
        assertEquals(NOW, harness.floor.now())
    }

    @Test
    fun aThrowAtEachStepEndsSavedOrHeldAndPosted() {
        val steps =
            listOf("read", "store", "insert", "floor", "state", "formatter", "sorter", "isRepeat", "setSeen", "after")
        steps.forEach { step ->
            val one = ReceivingHarness(folder.newFolder(step))
            one.broken.add(step)

            one.deliver(sms("hello"))

            val saved = runCatching { one.store.android.number(MessageKind.SMS, 1, "_id") }.isSuccess
            assertTrue(step, saved || one.held.list().isNotEmpty())
            assertEquals(step, 1, one.alerts.posted.size)
            assertFalse(step, one.isAnyInHand)
        }
    }

    @Test
    fun insertAndHeldFilesBothFailingPostTheLastCopy() {
        harness.broken.addAll(listOf("insert", "held"))

        harness.deliver(sms("hello"))

        assertEquals(
            "hello",
            harness.alerts.posted
                .single()
                .body,
        )
        assertEquals(
            AlertContent.LAST_COPY,
            harness.alerts.posted
                .single()
                .content,
        )
    }

    @Test
    fun aPostThatThrowsIsTriedOnceMore() {
        harness.alerts.throwNext = 1

        harness.deliver(sms("hello"))

        assertEquals(1, harness.alerts.posted.size)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aPostThatThrowsTwiceLeavesTheRowUnseenAndReleasesTheHand() {
        harness.alerts.throwNext = 2

        harness.deliver(sms("hello"))

        assertFalse(harness.store.isSeen(harness.store.smsRef(1)))
        assertFalse(harness.isAnyInHand)
        assertEquals("sorted", harness.events.last())
    }

    @Test
    fun withoutAQuickCheckTheChannelIsOther() {
        harness.broken.add("sorter")

        harness.deliver(sms("Your OTP is 482915"))

        val alert = harness.alerts.posted.single()
        assertEquals(AlertChannel.OTHER, alert.channel)
        assertNull(alert.codes)
    }

    @Test
    fun rawPartsThatCannotBeKeptBesideTheirRowAreHeld() {
        harness.disk.isFull = true

        harness.deliver(delivery("$SENDER|one ", "bad"))

        assertEquals(
            "one ",
            harness.alerts.posted
                .single()
                .body,
        )
        val file = harness.held.list().single()
        assertEquals(2, (file.message as HeldMessage.RawSms).pdus.size)
        assertTrue(file.isAlerted)
    }

    @Test
    fun aQuickCheckThatIsNotBackInTimeAlertsOnOther() {
        val slow = ReceivingHarness(folder.root, checks = BoundedCheck(limitMs = 50, hanging = AtomicInteger()))
        val release = CountDownLatch(1)
        slow.onStep = { if (it == "sorter") release.await() }

        slow.deliver(sms("Your OTP is 482915"))
        release.countDown()

        val alert = slow.alerts.posted.single()
        assertEquals(AlertChannel.OTHER, alert.channel)
        assertNull(alert.codes)
        assertFalse(slow.isAnyInHand)
    }

    @Test
    fun deliverTellsWhereTheMessageIs() {
        val saved = harness.receiver.deliver(sms("one"), harness.inHand.take())
        harness.store.refuses = true
        val held = harness.receiver.deliver(sms("two"), harness.inHand.take())

        assertEquals(harness.store.smsRef(1), (saved.kept as Kept.Row).ref)
        assertEquals(
            harness.held
                .list()
                .single()
                .id,
            (held.kept as Kept.InFile).id,
        )
        assertEquals(emptyList<AlertKey.LastCopy>(), saved.lastCopy + held.lastCopy)
    }

    @Test
    fun aSecondTryPostsItsLastCopyInPlaceOfTheFirst() {
        val small = ReceivingHarness(folder.root, reserveSize = 0)
        small.store.refuses = true
        small.disk.isFull = true

        val first = small.receiver.deliver(sms("a".repeat(1_500)), small.inHand.take())
        val again = small.receiver.read(sms("a".repeat(1_500)))
        val second = small.receiver.keep(again, small.inHand.take(), first.lastCopy)

        assertEquals(Kept.Nowhere, first.kept)
        assertEquals(2, first.lastCopy.size)
        assertEquals(first.lastCopy, second.lastCopy)
        assertEquals((first.lastCopy + second.lastCopy), small.alerts.posted.map { it.key })
    }

    @Test
    fun withoutAnAnswerTheMessageCountsAsAPossibleCode() {
        val muted = AlertState(muted = setOf("PHONE_NUMBER:+910000012345"))
        val spam = AlertState(spam = setOf("PHONE_NUMBER:+910000012345"))
        listOf("muted" to muted, "spam" to spam).forEach { (name, state) ->
            val one = ReceivingHarness(folder.newFolder(name))
            one.state.state = state
            one.broken.add("sorter")

            one.deliver(sms("hello"))

            val alert = one.alerts.posted.single()
            assertEquals(name, AlertWay.SOUND, alert.way)
            assertEquals(name, AlertChannel.OTHER, alert.channel)
        }
    }

    @Test
    fun withoutAnAnswerABlockedSenderIsStillHeldBack() {
        harness.state.state = blocked
        harness.broken.add("sorter")

        harness.deliver(sms("hello"))

        assertEquals(
            AlertWay.HOLD_BACK,
            harness.alerts.posted
                .single()
                .way,
        )
    }

    @Test
    fun rawPartsAreACopyOnlyWhenTheirTextWasKept() {
        harness.store.refuses = true
        harness.deliver(delivery("$SENDER|half ", "bad"))

        assertTrue(
            harness.held
                .list()
                .mapNotNull { it.message as? HeldMessage.RawSms }
                .single()
                .isCopy,
        )
    }

    @Test
    fun rawPartsAreNoCopyWhenTheyAreAllThatCouldBeKept() {
        // The reserve has room for the parts and not for the text, which is twice their size.
        val small = ReceivingHarness(folder.newFolder("small"), reserveSize = 4 * 1_024)
        small.store.refuses = true
        small.disk.isFull = true

        small.deliver(delivery("$SENDER|" + "a".repeat(3_000), "bad"))

        assertFalse(
            (
                small.held
                    .list()
                    .single()
                    .message as HeldMessage.RawSms
            ).isCopy,
        )
    }

    // The first copy is not yet marked as alerted, and the second is a repeat all the same.
    @Test
    fun theSameDeliveryTwiceBeforeTheFirstAlertIsConfirmedRingsOnce() {
        harness.alerts.confirms = false

        harness.deliver(sms("See you at six"))
        harness.deliver(sms("See you at six"))
        assertEquals(1, harness.alerts.posted.size)
        assertTrue(harness.isAnyInHand)
        harness.alerts.confirmAll()
        harness.alerts.confirmAll()

        assertEquals(listOf(AlertWay.SOUND, AlertWay.HOLD_BACK), harness.alerts.posted.map { it.way })
        assertEquals(1, harness.alerts.sounds.size)
        assertTrue(harness.store.isSeen(harness.store.smsRef(2)))
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun theSecondCopyAlertsWhenTheFirstTurnsOutNotShown() {
        harness.alerts.confirms = false
        repeat(3) { harness.deliver(sms("See you at six")) }

        harness.alerts.end = AlertEnd.NOT_SHOWING
        harness.alerts.confirmAll()
        harness.alerts.end = AlertEnd.SHOWING
        repeat(3) { harness.alerts.confirmAll() }

        assertEquals(
            listOf(AlertWay.SOUND, AlertWay.SOUND, AlertWay.HOLD_BACK),
            harness.alerts.posted.map { it.way },
        )
        assertEquals(1, harness.alerts.sounds.size)
        assertFalse(harness.isAnyInHand)
    }

    // Its alert then shows on an ordinary channel, which the late check must know after the process ends.
    @Test
    fun aQuickCheckThatFailsIsNotedAndOneThatAnswersIsNot() {
        harness.deliver(sms("See you at six"))
        assertFalse(harness.floor.isUnchecked(NOW))

        harness.broken.add("sorter")
        harness.clock = NOW + 5_000
        harness.deliver(sms("See you at seven"))

        assertTrue(harness.floor.isUnchecked(NOW + 5_000))
    }
}
