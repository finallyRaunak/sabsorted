package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.NewSms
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
            holdsRole = { harness.role() },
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

    @Test
    fun aSeenMarkThatCannotBeWrittenKeepsTheFile() {
        holdDelivery("$SENDER|hello")
        harness.broken.add("setSeen")

        assertFalse(retry().run())

        assertEquals(1, files().size)
        harness.broken.clear()
        assertTrue(retry().run())
        assertEquals(1, rows())
        assertTrue(harness.store.isSeen(harness.store.smsRef(1)))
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

    @Test
    fun aCopyWhoseRowIsNotFoundIsKeptAndNeverInserted() {
        harness.held.hold(HeldMessage.RawSms(delivery("$SENDER|half ", "bad").pdus, "3gpp", 1, NOW, isCopy = true))
        version = VERSION + 1

        assertTrue(retry().run())

        assertEquals(0, rows())
        assertEquals(1, files().size)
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
