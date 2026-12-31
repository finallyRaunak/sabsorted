// Receiving: every way a message can come in and be kept, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.fake.FakeHeldNotices
import com.itoolverse.sabsorted.messaging.fake.FakeUniqueWork
import com.itoolverse.sabsorted.messaging.fake.fakePictureStore
import com.itoolverse.sabsorted.messaging.mms.Notices
import com.itoolverse.sabsorted.messaging.mms.notice
import com.itoolverse.sabsorted.messaging.receive.AfterReceive
import com.itoolverse.sabsorted.messaging.receive.ArrivalClock
import com.itoolverse.sabsorted.messaging.receive.BoundedCheck
import com.itoolverse.sabsorted.messaging.receive.Deliveries
import com.itoolverse.sabsorted.messaging.receive.HeldRetries
import com.itoolverse.sabsorted.messaging.receive.HoldMemory
import com.itoolverse.sabsorted.messaging.receive.HoldRetry
import com.itoolverse.sabsorted.messaging.receive.IncomingSms
import com.itoolverse.sabsorted.messaging.receive.NOW
import com.itoolverse.sabsorted.messaging.receive.PduReader
import com.itoolverse.sabsorted.messaging.receive.ReceiveMemory
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.ReceivingHarness
import com.itoolverse.sabsorted.messaging.receive.SecondChance
import com.itoolverse.sabsorted.messaging.receive.StoredSeenMarks
import com.itoolverse.sabsorted.messaging.receive.delivery
import com.itoolverse.sabsorted.messaging.receive.textReader
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/** A notice of a picture message from the marked number, with a marked subject. */
private fun markedNotice(): ByteArray =
    ByteArrayOutputStream()
        .apply {
            fun octets(vararg values: Int) = values.forEach { write(it) }

            fun string(text: String) {
                write(text.toByteArray())
                write(0)
            }
            octets(0x8C, 0x82, 0x98)
            string("T-1")
            octets(0x8D, 0x92)
            val from = "$MARK_NUMBER/TYPE=PLMN"
            octets(0x89, from.length + 2, 0x80)
            string(from)
            octets(0x96)
            string("$MARK_TEXT $MARK_NAME")
            octets(0x8A, 0x80, 0x8E, 2, 0x10, 0x00, 0x88, 5, 0x81, 3, 3, 0xF4, 0x80, 0x83)
            string("http://mmsc.invalid/1")
        }.toByteArray()

/** A push that says it is a notice and cannot be read. */
private fun brokenNotice() = byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x05) + MARK_ALL.toByteArray()

private fun part(text: String) = "$MARK_NUMBER|$text"

/** One phone over [ReceivingHarness], in which [trip] is told of every call that can fail. */
private class Phone(
    val folder: File,
    private val trip: Trip,
) {
    val harness = ReceivingHarness(folder, reserveSize = 16 * 1024, sorter = SORTER).also { it.disk.isFast = true }
    private val pictures = fakePictureStore(harness.store.android)
    val notices = Notices({ pictures.also { trip.step() } }, { harness.heldFiles() })
    private val reader = PduReader { pdu, format -> textReader.read(pdu, format).also { trip.step() } }
    var receiver = newReceiver()

    init {
        harness.alerts.marks = StoredSeenMarks(harness.store, harness.held, pictures::setSeen)
        harness.onStep = { trip.step() }
    }

    private fun newReceiver() =
        Receiver(
            parts = harness,
            reader = reader,
            afterReceive = {
                trip.step()
                AfterReceive { trip.step() }
            },
            elapsed = { 5L },
            memory = ReceiveMemory(ArrivalClock { NOW }, Deliveries()),
            checks = BoundedCheck(),
        )

    fun deliver(raw: IncomingSms) = receiver.deliver(raw, harness.inHand.take())

    fun announce(raw: IncomingSms) = SecondChance(harness, receiver) { true }.announced(raw, harness.inHand.take())

    fun notice(bytes: ByteArray) = receiver.notice({ notices }, bytes, 2, harness.inHand.take())

    val work = FakeUniqueWork()

    /** As a new process: what is held is put into the store, and the job for what still waits is set. */
    fun retry() {
        receiver = newReceiver()
        val held =
            HoldRetry(
                parts = harness,
                receiver = receiver,
                inHand = harness.inHand,
                notices = { FakeHeldNotices() },
                reader = reader,
                appVersion = 8,
                access =
                    object : SmsAccess {
                        override fun isReady() = true
                    },
                memory = HoldMemory(),
            )
        HeldRetries(held::waitingSince, work, clock = { NOW }).now()
    }
}

private val SORTER by lazy { MessageSorter() }

class ReceivePrivacyTest {
    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    internal val watch = Watch()

    private var runs = 0

    /**
     * [path] with each of its calls failing in turn, then what a later process makes of what it left. With none
     * failing, [reached] has to be true of what is on the phone.
     */
    @Suppress("LongParameterList") // What one path may differ in from another.
    private fun everyWay(
        name: String,
        atLeast: Int,
        reached: (ReceivingHarness) -> Boolean,
        arrange: (ReceivingHarness) -> Unit = {},
        /** A later process puts what was held into the store; not what cannot be read or is a notice. */
        isStoredLater: Boolean = true,
        path: (Phone) -> Unit,
    ) = watch.sweep(atLeast) { trip ->
        val phone = Phone(folder.newFolder("run${runs++}"), trip)
        arrange(phone.harness)
        watch.always { at ->
            phone.work.asked.forEach { (job, request) -> watch.work(at, job, request) }
            watch.alerts(at, phone.harness.alerts.posted, problems = phone.harness.alerts.problems)
        }
        // A forced error may leave the handling of a delivery: what nothing catches ends the process by design.
        watch.leaving(name, mayPass = true) { path(phone) }
        if (!trip.isHit) assertTrue("$name did not get there", reached(phone.harness))
        // What refused it works again, as after room was made.
        phone.harness.store.refuses = false
        phone.harness.disk.isFull = false
        watch.leaving("$name, held retry", mayPass = true) { phone.retry() }
        if (!trip.isHit) assertEquals("$name, stored later", isStoredLater, phone.harness.saved() > 0)
        // Searched already: left there, every later run would read it again.
        phone.folder.deleteRecursively()
    }

    private val refusing: (ReceivingHarness) -> Unit = { it.store.refuses = true }

    private val full: (ReceivingHarness) -> Unit = {
        it.store.refuses = true
        it.disk.isFull = true
    }

    private fun ReceivingHarness.saved() = store.android.count("sms") + store.android.count("pdu")

    private val stored: (ReceivingHarness) -> Boolean = { it.saved() > 0 && it.alerts.posted.isNotEmpty() }

    private val held: (ReceivingHarness) -> Boolean = {
        it.held
            .list()
            .orEmpty()
            .isNotEmpty() && it.saved() == 0L
    }

    @Test
    fun `a message of one part and one of several`() {
        everyWay("one part", 14, stored) { it.deliver(delivery(part(MARK_TEXT))) }
        everyWay("a code", 14, stored) { it.deliver(delivery(part(MARK_OTP))) }
        everyWay("several parts", 15, stored) { it.deliver(delivery(part(MARK_OTP), part(" $MARK_NAME"))) }
    }

    @Test
    fun `a message with a part, or all of it, that cannot be read`() {
        everyWay("one part unreadable", 16, stored) { it.deliver(delivery(part(MARK_TEXT), "bad $MARK_ALL")) }
        everyWay("none readable", 12, held, isStoredLater = false) { it.deliver(delivery("bad $MARK_ALL")) }
    }

    @Test
    fun `a message the store refuses goes to a held file, or to the reserve`() {
        everyWay("held", 30, held, refusing) { it.deliver(delivery(part(MARK_OTP))) }
        everyWay("reserve", 30, held, full) { it.deliver(delivery(part(MARK_OTP))) }
        everyWay("held raw", 12, held, refusing, isStoredLater = false) { it.deliver(delivery("bad $MARK_ALL")) }
    }

    @Test
    fun `the second announcement, alone and after the first`() {
        everyWay("second alone", 16, stored) { it.announce(delivery(part(MARK_OTP))) }
        everyWay("second after first", 15, stored) {
            it.deliver(delivery(part(MARK_OTP)))
            it.announce(delivery(part(MARK_OTP)))
        }
    }

    @Test
    fun `a notice of a picture message, saved, held and unreadable`() {
        everyWay("notice", 12, stored) { it.notice(markedNotice()) }
        everyWay("notice held", 24, held, refusing, isStoredLater = false) { it.notice(markedNotice()) }
        everyWay("notice unreadable", 20, held, isStoredLater = false) { it.notice(brokenNotice()) }
    }

    @Test
    fun `the marks do reach what may hold them, so that the search could have found them elsewhere`() {
        val phone = Phone(folder.newFolder("control"), Trip(-1, FAULTS.first()))

        phone.notice(markedNotice())
        phone.harness.store.refuses = true
        phone.deliver(delivery(part(MARK_OTP)))

        val written =
            File(phone.folder, "incoming_hold")
                .walkTopDown()
                .filter { it.isFile }
                .joinToString { readable(it.readBytes()) }
        assertEquals(EVERY_MARK - Mark.NAME, marksIn(written))
        val alerts = phone.harness.alerts.posted
        assertTrue(alerts.any { Mark.NUMBER in marksIn(it.sender.orEmpty()) })
        assertTrue(alerts.any { Mark.CODE in marksIn(it.body.orEmpty()) })
    }
}
