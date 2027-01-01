package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.fake.FakeHeldNotices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.concurrent.thread

private const val VERSION = 7L
private const val NOTICE_AT = NOW + 123

/** Held messages put into Android's store later, each exactly once (DATA-19). */
class HoldRetryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val harness by lazy { ReceivingHarness(folder.root) }
    private val notices = FakeHeldNotices()
    private var version = VERSION
    private var reader: PduReader = textReader
    private var memory = HoldMemory()

    private fun retry() =
        HoldRetry(
            parts = harness,
            receiver = harness.receiver,
            inHand = harness.inHand,
            notices = { notices },
            reader = { pdu, format -> reader.read(pdu, format) },
            appVersion = version,
            access =
                object : SmsAccess {
                    override fun isReady() = harness.role()
                },
            memory = memory,
        )

    /** As a new process finds the phone. */
    private fun restart() {
        harness.restart()
        memory = HoldMemory()
    }

    /** A delivery the store refused; the store takes writes again afterwards. */
    private fun holdDelivery(vararg parts: String) {
        harness.store.refuses = true
        harness.deliver(delivery(*parts))
        harness.store.refuses = false
        harness.events.clear()
    }

    private fun hello(atMs: Long = NOW) = NewSms(SENDER, "hello", atMs, NOW - 1_000, 1)

    private fun rows() =
        (1L..10L).count { runCatching { harness.store.android.number(MessageKind.SMS, it, "_id") }.isSuccess }

    private fun files() = harness.held.list()

    private fun posted() = harness.alerts.posted.map { it.key.tag }

    private fun heldKey() =
        harness.alerts.posted
            .first()
            .key

    @Test
    fun withNothingHeldNothingIsLeft() {
        assertTrue(retry().run())
        assertEquals(emptyList<String>(), harness.events)
    }

    @Test
    fun aFileNotTriedIsInsertedWithoutALookUpAndThenDeleted() {
        holdDelivery("$SENDER|hello")

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertFalse("findSms" in harness.events)
        assertEquals(emptyList<HeldFile>(), files())
        assertEquals(listOf(harness.store.smsRef(1)), harness.followed.takeLast(1))
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aTriedFileWhoseRowIsThereIsNotInsertedAgain() {
        holdDelivery("$SENDER|hello")
        harness.held.markTried(files().single().id)
        harness.store.insert(hello())
        harness.events.clear()

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertFalse("insert" in harness.events)
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aTriedFileWithNoRowIsInserted() {
        holdDelivery("$SENDER|hello")
        harness.held.markTried(files().single().id)
        // Equal in all but the millisecond of arrival.
        harness.store.insert(hello(NOW + 1))

        assertTrue(retry().run())

        assertEquals(2, rows())
    }

    @Test
    fun aLookUpThatFailsInserts() {
        holdDelivery("$SENDER|hello")
        harness.held.markTried(files().single().id)
        harness.store.insert(hello())
        harness.broken.add("findSms")

        assertTrue(retry().run())

        assertEquals(2, rows())
    }

    @Test
    fun oneRowAnswersForOneFileOnly() {
        repeat(2) { harness.held.markTried(harness.held.hold(HeldMessage.Sms(hello()))!!) }
        harness.store.insert(hello())

        assertTrue(retry().run())

        assertEquals(2, rows())
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun twoEqualFilesEndAsTwoRowsAfterARestartBetweenThem() {
        holdDelivery("$SENDER|hello")
        holdDelivery("$SENDER|hello")
        // The process ended after the first was inserted.
        val first = files().first()
        harness.held.markTried(first.id)
        harness.store.insert(hello(first.message.arrivedAtMs))
        restart()

        assertTrue(retry().run())

        assertEquals(2, rows())
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aRefusedInsertLeavesTheFileMarkedAsTried() {
        holdDelivery("$SENDER|hello")
        harness.store.refuses = true

        assertFalse(retry().run())

        assertTrue(files().single().isTried)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aFileWhoseMarkCannotBeWrittenIsLookedUpFirstAndCountsAsTried() {
        holdDelivery("$SENDER|hello")
        harness.disk.isFull = true
        harness.store.refuses = true

        retry().run()

        assertTrue("findSms" in harness.events)
        assertFalse(files().single().isTried)
        harness.store.refuses = false
        harness.disk.isFull = false
        harness.store.insert(hello())
        harness.events.clear()

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertFalse("insert" in harness.events)
    }

    @Test
    fun anAlertedFileMakesTheRowSeenAndItsAlertMovesWithoutASound() {
        holdDelivery("$SENDER|hello")
        val held = heldKey()

        retry().run()

        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
        assertEquals(listOf(held.tag, "SMS:1:$NOW"), posted())
        assertEquals(
            AlertWay.SILENT,
            harness.alerts.posted
                .last()
                .way,
        )
        assertNull(
            harness.alerts.posted
                .last()
                .receivedElapsedMs,
        )
        assertEquals(listOf(held), harness.alerts.removed)
    }

    @Test
    fun theHeldAlertStaysUntilTheRowsOwnShows() {
        holdDelivery("$SENDER|hello")
        harness.alerts.end = AlertEnd.NOT_SHOWING

        retry().run()

        assertEquals(2, posted().size)
        assertEquals(emptyList<AlertKey>(), harness.alerts.removed)
    }

    @Test
    fun aDismissedHeldAlertIsNotPostedAgain() {
        holdDelivery("$SENDER|hello")
        harness.alerts.remove(heldKey())

        assertTrue(retry().run())

        assertEquals(1, posted().size)
        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
        assertEquals(emptyList<HeldFile>(), files())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aSenderBlockedSinceLosesTheHeldAlert() {
        holdDelivery("$SENDER|hello")
        val held = heldKey()
        harness.state.state = AlertState(blocked = setOf("PHONE_NUMBER:+910000012345"))

        retry().run()

        assertEquals(
            AlertWay.HOLD_BACK,
            harness.alerts.posted
                .last()
                .way,
        )
        assertEquals(listOf(held), harness.alerts.removed)
    }

    @Test
    fun aFileNeverAlertedGetsTheRowsAlertAsAFirstOne() {
        harness.alerts.end = AlertEnd.NOT_SHOWING
        holdDelivery("$SENDER|hello")
        harness.alerts.end = AlertEnd.SHOWING

        assertTrue(retry().run())

        assertEquals("SMS:1:$NOW", posted().last())
        assertEquals(
            AlertWay.SOUND,
            harness.alerts.posted
                .last()
                .way,
        )
        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
    }

    @Test
    fun aFirstAlertThatDoesNotShowLeavesTheRowUnseen() {
        harness.alerts.end = AlertEnd.NOT_ALLOWED
        holdDelivery("$SENDER|hello")

        assertTrue(retry().run())

        assertFalse(harness.store.isSeen(harness.store.smsRef(1)))
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aFileNotYetAlertedIsLeftWhileADeliveryIsInHand() {
        harness.alerts.confirms = false
        holdDelivery("$SENDER|hello")

        assertFalse(retry().run())

        assertEquals(0, rows())
        harness.alerts.confirmAll()
        assertTrue(retry().run())
        assertEquals(1, rows())
    }

    // The row then rings at most once more, through the check for missed alerts.
    @Test
    fun aSeenMarkThatCannotBeWrittenDoesNotKeepTheFile() {
        holdDelivery("$SENDER|hello")
        harness.broken.add("setSeen")

        assertTrue(retry().run())

        assertTrue("setSeen" in harness.events)
        assertEquals(emptyList<HeldFile>(), files())
        assertEquals(1, rows())
    }

    @Test
    fun withoutTheRoleNothingIsTried() {
        holdDelivery("$SENDER|hello")
        harness.role = { false }

        assertFalse(retry().run())

        assertEquals(0, rows())
        assertFalse(files().single().isTried)
    }

    @Test
    fun twoRunsAtOnceInsertOnce() {
        holdDelivery("$SENDER|hello")
        var second: Thread? = null
        harness.onStep = {
            if (it == "insert" && second == null) {
                second = thread { retry().run() }
                // It cannot finish while this one is in the middle of its insert.
                second!!.join(200)
            }
        }

        retry().run()
        second!!.join()

        assertEquals(1, rows())
    }

    @Test
    fun aDeliveryGoesThroughWhileTheStoreIsAsked() {
        holdDelivery("$SENDER|hello")
        var through = false
        var started = false
        harness.onStep = {
            if (it == "insert" && !started) {
                started = true
                val delivery = thread { harness.deliver(sms("other")) }
                delivery.join(2_000)
                through = !delivery.isAlive
            }
        }

        retry().run()

        assertTrue(through)
    }

    @Test
    fun aMessageThatCannotBeReadWaitsForAnUpdate() {
        holdDelivery("bad")
        reader = PduReader { _, _ -> SmsPart(SENDER, "read at last", NOW - 1_000) }

        assertTrue(retry().run())

        assertEquals(0, rows())
        assertEquals(1, files().size)

        version = VERSION + 1
        assertTrue(retry().run())

        assertEquals(1, rows())
        assertEquals(emptyList<HeldFile>(), files())
        assertEquals("SMS:1:$NOW", posted().last())
        assertEquals(
            "read at last",
            harness.alerts.posted
                .last()
                .body,
        )
    }

    @Test
    fun oneReadInPartAfterAnUpdateKeepsTheRawPartsBesideItsRow() {
        holdDelivery("bad one", "bad two")
        reader = PduReader { pdu, _ -> SmsPart(SENDER, "half", NOW - 1_000).takeIf { String(pdu) == "bad one" } }
        version = VERSION + 1

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aRawCopyOfAHeldTextNeverBecomesAMessageAndGoesBesideItsRow() {
        holdDelivery("$SENDER|half ", "bad")
        assertEquals(2, files().size)
        version = VERSION + 1

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(emptyList<HeldFile>(), files())
    }

    private fun holdCopy() =
        harness.held.hold(HeldMessage.RawSms(delivery("$SENDER|half ", "bad").pdus, "3gpp", 1, NOW, isCopy = true))

    @Test
    fun aCopyWhoseMessageIsGoneIsDeletedAndNeverInserted() {
        holdCopy()

        assertTrue(retry().run())

        assertEquals(0, rows())
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aCopyIsKeptWhileTheStoreGivesNoAnswer() {
        holdCopy()
        harness.broken.add("findSmsAnyText")

        retry().run()

        assertEquals(1, files().size)
    }

    @Test
    fun aCopyIsKeptWhileItsTextIsStillHeld() {
        holdDelivery("$SENDER|half ", "bad")
        harness.store.refuses = true

        retry().run()

        assertEquals(2, files().size)
    }

    @Test
    fun aCopyGoesBesideARowThatHasLessOfItsText() {
        harness.store.insert(NewSms(SENDER, "half ", NOW, NOW - 1_000, 1))
        holdCopy()
        reader = PduReader { pdu, _ -> SmsPart(SENDER, String(pdu), NOW - 1_000) }

        assertTrue(retry().run())

        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(emptyList<HeldFile>(), files())
    }

    // An update may read a part that comes before the one the row's sent time was taken from.
    @Test
    fun aCopyFindsItsRowByTheSentTimeOfAnyOfItsParts() {
        harness.store.insert(NewSms(SENDER, "second", NOW, NOW - 1_000, 1))
        harness.held.hold(HeldMessage.RawSms(delivery("first", "second").pdus, "3gpp", 1, NOW, isCopy = true))
        reader =
            PduReader { pdu, _ ->
                SmsPart(SENDER, String(pdu), if (String(pdu) == "first") NOW - 2_000 else NOW - 1_000)
            }

        assertTrue(retry().run())

        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
    }

    private fun holdOnlyCopy() =
        harness.held.hold(HeldMessage.RawSms(delivery("$SENDER|half ", "bad").pdus, "3gpp", 1, NOW))!!

    @Test
    fun theOnlyCopyWithAPartThatCanBeReadDoesNotWaitForAnUpdate() {
        holdOnlyCopy()

        assertTrue(retry().run())

        assertEquals(1, rows())
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(emptyList<HeldFile>(), files())
    }

    private fun tries(
        isRestarted: Boolean,
        times: Int = 5,
    ) = repeat(times) {
        if (isRestarted) restart()
        retry().run()
    }

    private fun aDeleteThatFails(isRestarted: Boolean) {
        holdDelivery("$SENDER|hello")
        harness.broken.add("findSms")
        harness.disk.isDeleteRefused = true

        tries(isRestarted)

        assertEquals(1, rows())
        harness.disk.isDeleteRefused = false
        tries(isRestarted, times = 1)
        assertEquals(emptyList<HeldFile>(), files())
        assertEquals(1, rows())
    }

    @Test
    fun aDeleteThatFailsNeverAddsARow() = aDeleteThatFails(isRestarted = false)

    @Test
    fun aDeleteThatFailsNeverAddsARowAfterRestarts() = aDeleteThatFails(isRestarted = true)

    private fun restThatCannotBeKept(
        isRestarted: Boolean,
        isDiskFull: Boolean,
    ) {
        holdOnlyCopy()
        version = VERSION + 1
        if (isDiskFull) harness.disk.isFull = true else harness.disk.isBesideRefused = true
        // With a full disk nothing can be noted in the file, so only a store that answers can tell.
        if (!isDiskFull || !isRestarted) {
            harness.broken.add("findSms")
            harness.broken.add("findSmsAnyText")
        }

        tries(isRestarted)

        assertEquals(1, rows())
        assertEquals(1, files().size)
        harness.disk.isFull = false
        harness.disk.isBesideRefused = false
        harness.broken.clear()
        tries(isRestarted, times = 1)
        // With nothing noted in the file a new process cannot know of the row, once the disk takes the
        // mark again: one more, for the mark that failed.
        assertEquals(if (isDiskFull && isRestarted) 2 else 1, rows())
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(rows().toLong()), NOW))
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aRestThatCannotBeKeptNeverAddsARow() = restThatCannotBeKept(isRestarted = false, isDiskFull = false)

    @Test
    fun aRestThatCannotBeKeptNeverAddsARowAfterRestarts() = restThatCannotBeKept(isRestarted = true, isDiskFull = false)

    @Test
    fun norOnAFullDisk() = restThatCannotBeKept(isRestarted = false, isDiskFull = true)

    @Test
    fun norOnAFullDiskAfterRestarts() = restThatCannotBeKept(isRestarted = true, isDiskFull = true)

    @Test
    fun aSeenMarkThatFailsNeverAddsARow() {
        holdDelivery("$SENDER|hello")
        harness.broken.add("findSms")
        harness.broken.add("setSeen")

        tries(isRestarted = true)

        assertEquals(1, rows())
    }

    private fun aRowThePersonDeleted(isRestarted: Boolean) {
        holdDelivery("$SENDER|hello")
        harness.disk.isDeleteRefused = true
        retry().run()
        harness.store.remove(harness.store.smsRef(1))
        harness.disk.isDeleteRefused = false

        tries(isRestarted)

        assertEquals(0, rows())
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aMessageThePersonDeletedDoesNotComeBack() = aRowThePersonDeleted(isRestarted = false)

    @Test
    fun aMessageThePersonDeletedDoesNotComeBackAfterARestart() = aRowThePersonDeleted(isRestarted = true)

    @Test
    fun aCheckOfAccessWithoutAnAnswerWaits() {
        holdDelivery("$SENDER|hello")
        harness.role = { error("made-up failure") }

        assertFalse(retry().run())

        assertEquals(0, rows())
    }

    @Test
    fun anAlertConfirmedWhileTheFilesAreReadDoesNotSoundAgain() {
        harness.alerts.confirms = false
        holdDelivery("$SENDER|hello")
        harness.alerts.confirms = true
        harness.afterList = {
            harness.afterList = {}
            harness.alerts.confirmAll()
        }

        assertTrue(retry().run())

        assertEquals(
            AlertWay.SILENT,
            harness.alerts.posted
                .last()
                .way,
        )
    }

    @Test
    fun aReserveThatCannotBeReadCountsAsSomethingHeld() {
        harness.isReserveUnreadable = true

        assertFalse(retry().run())
    }

    private fun holdNotice(isReadable: Boolean = true) =
        harness.held.hold(HeldMessage.Notice("notice".toByteArray(), isReadable, 1, NOTICE_AT))!!

    @Test
    fun aHeldNoticeIsInsertedAndItsAlertMovesToTheRow() {
        val id = holdNotice()
        harness.held.markAlerted(id, true)
        harness.alerts.posted.clear()
        harness.alerts.post(heldAlert(id)) {}

        assertTrue(retry().run())

        assertEquals(listOf("read", "insert"), notices.calls)
        assertEquals("MMS:1:${NOTICE_AT / 1_000 * 1_000}", posted().last())
        assertTrue(notices.rows.single().isSeen)
        assertEquals(listOf<AlertKey>(AlertKey.Held(id)), harness.alerts.removed)
        assertEquals(emptyList<HeldFile>(), files())
    }

    // What follows a row, the fetch among it, is started also by a try that the worker alone made.
    @Test
    fun theRowOfAHeldNoticeIsPassedOnToWhatFollowsAReceivedMessage() {
        for (isDismissed in listOf(false, true)) {
            val id = holdNotice()
            harness.held.markAlerted(id, isDismissed)
            harness.followed.clear()

            assertTrue(retry().run())

            val row = MessageRef(MessageKind.MMS, notices.rows.size.toLong())
            assertEquals(listOf<MessageRef?>(row), harness.followed)
            memory = HoldMemory()
        }
    }

    @Test
    fun aTriedNoticeWhoseRowIsThereIsNotInsertedAgain() {
        harness.held.markTried(holdNotice())
        notices.insert(HeldMessage.Notice("notice".toByteArray(), true, 1, NOTICE_AT))

        assertTrue(retry().run())

        assertEquals(1, notices.rows.size)
        assertEquals(emptyList<HeldFile>(), files())
    }

    @Test
    fun aNoticeThatCouldNotBeReadWaitsForAnUpdate() {
        holdNotice(isReadable = false)

        assertTrue(retry().run())
        assertEquals(emptyList<String>(), notices.calls)

        version = VERSION + 1
        assertTrue(retry().run())
        assertEquals(1, notices.rows.size)
    }

    private fun heldAlert(id: String) =
        alertsOf(
            SavedMessage(
                Kept.InFile(id),
                SENDER,
                null,
                1,
                NOTICE_AT,
                null,
                com.itoolverse.sabsorted.messaging.alert.AlertContent.PICTURE_WAITING,
            ),
            Judged(),
            null,
            "copy",
        ).single()
}
