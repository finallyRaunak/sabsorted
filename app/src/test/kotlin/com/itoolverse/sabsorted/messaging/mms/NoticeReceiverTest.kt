package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.fake.fakePictureStore
import com.itoolverse.sabsorted.messaging.receive.HoldMemory
import com.itoolverse.sabsorted.messaging.receive.HoldRetry
import com.itoolverse.sabsorted.messaging.receive.NOW
import com.itoolverse.sabsorted.messaging.receive.ReceivingHarness
import com.itoolverse.sabsorted.messaging.receive.StoredSeenMarks
import com.itoolverse.sabsorted.messaging.receive.textReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val UNREADABLE = byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x05)

class NoticeReceiverTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val phone by lazy { ReceivingHarness(folder.root) }
    private val pictures by lazy { fakePictureStore(phone.store.android) }
    private val notices by lazy { Notices({ pictures }, { phone.heldFiles() }) }

    private fun receive(bytes: ByteArray = LAB_NOTICE): NoticeEnd {
        phone.alerts.marks = StoredSeenMarks(phone.store, phone.held, pictures::setSeen)
        return phone.receiver.notice({ notices }, bytes, 2, phone.inHand.take())
    }

    @Test
    fun aSavedNoticeIsAlertedAndThenMarkedSeen() {
        // A floor later than the notice, which must come down to it.
        phone.floor.startAt(NOW + 10_000)

        val end = receive() as NoticeEnd.Saved

        val alert = phone.alerts.posted.single()
        assertEquals(AlertKey.Row(end.ref, end.dateMs), alert.key)
        assertEquals("MMS:${end.ref.id}:${end.dateMs}", alert.key.tag)
        assertEquals(AlertContent.PICTURE_WAITING, alert.content)
        assertEquals(listOf<Any?>(LAB_SENDER, null, 2), listOf(alert.sender, alert.body, alert.subId))
        assertEquals(1L, phone.store.android.number(MessageKind.MMS, end.ref.id, "seen"))
        assertEquals(end.dateMs, phone.floor.now())
        assertEquals(listOf<MessageRef?>(end.ref), phone.followed)
        assertFalse(phone.isAnyInHand)
    }

    // On the very first message of all, a death after the save must not leave the next to set the floor past it.
    @Test
    fun theFloorIsLoweredBeforeTheNoticeIsSaved() {
        var floorAtSave: Long? = null
        var arrivedAt = 0L
        val saving =
            NoticeReceive { bytes, subId, atMs ->
                floorAtSave = phone.floor.now()
                arrivedAt = atMs
                notices.save(bytes, subId, atMs)
            }
        phone.floor.startAt(NOW + 10_000)

        phone.receiver.notice({ saving }, LAB_NOTICE, 2, phone.inHand.take())

        assertEquals(arrivedAt, floorAtSave)
    }

    @Test
    fun aFloorThatCannotBeWrittenStopsNoSave() {
        phone.broken.add("floor")

        assertTrue(receive() is NoticeEnd.Saved)
        assertEquals(1, phone.alerts.posted.size)
    }

    @Test
    fun theMessageIsInHandUntilItsAlertIsSettled() {
        phone.alerts.confirms = false

        val end = receive() as NoticeEnd.Saved

        assertTrue(phone.inHand.holds(end.ref))
        phone.alerts.confirmAll()
        assertFalse(phone.isAnyInHand)
    }

    @Test
    fun aRepeatAlertsNothingButTheStartUpWorkStillRuns() {
        receive()
        phone.followed.clear()

        receive()

        assertEquals(1, phone.alerts.posted.size)
        assertEquals(listOf<MessageRef?>(null), phone.followed)
        assertFalse(phone.isAnyInHand)
    }

    @Test
    fun anotherPushMessageAlertsNothing() {
        receive(byteArrayOf(0x8C.toByte(), 0x86.toByte()))

        assertEquals(0, phone.alerts.posted.size)
        assertFalse(phone.isAnyInHand)
    }

    @Test
    fun aHeldNoticeIsAlertedUnderItsOwnTag() {
        phone.store.refuses = true

        val end = receive() as NoticeEnd.Held

        val alert = phone.alerts.posted.single()
        assertEquals(AlertKey.Held(end.fileId), alert.key)
        assertEquals(AlertContent.PICTURE_WAITING, alert.content)
        assertTrue(
            phone.held
                .list()
                .single()
                .isAlerted,
        )
    }

    @Test
    fun anUnreadableNoticeSaysSo() {
        receive(UNREADABLE)

        assertEquals(
            AlertContent.UNREADABLE_PICTURE,
            phone.alerts.posted
                .single()
                .content,
        )
    }

    @Test
    fun aNoticeThatCouldNotBeKeptIsTheLastCopy() {
        phone.store.refuses = true
        phone.broken.add("held")

        receive()

        val alert = phone.alerts.posted.single()
        assertTrue(alert.key is AlertKey.LastCopy)
        assertEquals(AlertContent.NOT_KEPT_PICTURE, alert.content)
        assertEquals(LAB_SENDER, alert.sender)
    }

    private fun retry(): HoldRetry {
        val access =
            object : SmsAccess {
                override fun isReady() = true
            }
        return HoldRetry(phone, phone.receiver, phone.inHand, { notices }, textReader, 7, access, HoldMemory())
    }

    private fun sounds() = phone.alerts.posted.count { it.way == AlertWay.SOUND }

    @Test
    fun repeatsOfAHeldNoticeGiveOneRowAndOneSound() {
        phone.store.refuses = true
        receive()
        receive()
        receive()
        phone.store.refuses = false

        assertTrue(retry().run())

        assertEquals(1L, phone.store.android.count("pdu"))
        assertEquals(1, sounds())
        assertEquals(emptyList<Any>(), phone.held.list())
    }

    @Test
    fun aRepeatAfterTheStoreRecoveredAndBeforeTheRetryMakesNoSecondRow() {
        phone.store.refuses = true
        receive()
        phone.store.refuses = false

        assertEquals(NoticeEnd.Repeat, receive())
        assertTrue(retry().run())

        assertEquals(1L, phone.store.android.count("pdu"))
        assertEquals(1, sounds())
    }

    @Test
    fun aNoticeHeldByAProcessThatEndedBeforeItsAlertStillSounds() {
        phone.store.refuses = true
        notices.save(LAB_NOTICE, 2, NOW - 5_000)

        assertEquals(NoticeEnd.Repeat, receive())
        phone.store.refuses = false
        phone.alerts.marks = StoredSeenMarks(phone.store, phone.held, pictures::setSeen)
        assertTrue(retry().run())

        assertEquals(1L, phone.store.android.count("pdu"))
        assertEquals(1, sounds())
    }

    @Test
    fun aHeldNoticeGetsItsRowLaterAndOnlyOne() {
        phone.store.refuses = true
        receive()
        phone.store.refuses = false
        val access =
            object : SmsAccess {
                override fun isReady() = true
            }
        val retry = HoldRetry(phone, phone.receiver, phone.inHand, { notices }, textReader, 7, access, HoldMemory())

        assertTrue(retry.run())
        assertTrue(retry.run())

        assertEquals(1L, phone.store.android.count("pdu"))
        assertEquals(1L, phone.store.android.count("addr"))
        assertEquals(emptyList<Any>(), phone.held.list())
    }
}
