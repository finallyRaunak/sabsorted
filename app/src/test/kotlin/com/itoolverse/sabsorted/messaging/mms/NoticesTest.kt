package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.fakePictureStore
import com.itoolverse.sabsorted.messaging.receive.HeldFiles
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val AT_MS = 1_800_000_000_789L
private const val AT_SECOND_MS = 1_800_000_000_000L
private val UNREADABLE = byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x05)
private val DELIVERY_REPORT = byteArrayOf(0x8C.toByte(), 0x86.toByte())

class NoticesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val android = FakeReceiveTables()
    private val phone = MadePhone()
    private val store = fakePictureStore(android, phone)
    private val held by lazy {
        val reserve = ReserveFile(File(folder.root, "reserve"), 4096).also { it.prepare() }
        StoredHeldFiles(File(folder.root, "hold"), reserve, appVersion = 1)
    }
    private val notices by lazy { Notices({ store }, { held }) }

    private fun save(
        bytes: ByteArray = LAB_NOTICE,
        atMs: Long = AT_MS,
    ) = notices.save(bytes, 2, atMs)

    private fun heldNotice(bytes: ByteArray = LAB_NOTICE) = HeldMessage.Notice(bytes, true, 2, AT_MS)

    @Test
    fun aNoticeIsSavedWithItsSenderAndExpiry() {
        val end = save() as NoticeEnd.Saved

        assertEquals(MessageKind.MMS, end.ref.kind)
        assertEquals(LAB_SENDER, end.sender)
        assertEquals(AT_SECOND_MS, end.dateMs)
        assertEquals(AT_SECOND_MS / 1_000 + 259_200, android.number(MessageKind.MMS, end.ref.id, "exp"))
        assertEquals(2L, android.number(MessageKind.MMS, end.ref.id, "sub_id"))
        assertEquals("T1", android.pictureText(end.ref.id, "tr_id"))
        assertEquals(LAB_LOCATION, android.pictureText(end.ref.id, "ct_l"))
        assertEquals(listOf("137 $LAB_SENDER 106"), android.addressesOf(end.ref.id))
        assertEquals(emptyList<Any>(), held.list())
    }

    @Test
    fun aRepeatedNoticeIsNotInsertedTwice() {
        save()

        assertEquals(NoticeEnd.Repeat, save(atMs = AT_MS + 5_000))
        assertEquals(1L, android.count("pdu"))
        assertEquals(1L, android.count("addr"))
    }

    @Test
    fun theRepeatFinishesARowThatWasLeftWithNoSender() {
        // As a process that ended between the two writes leaves it.
        android.refusesAddresses = true
        val first = save() as NoticeEnd.Saved
        android.refusesAddresses = false

        assertEquals(NoticeEnd.Repeat, save())

        assertEquals(1L, android.count("pdu"))
        assertEquals(listOf("137 $LAB_SENDER 106"), android.addressesOf(first.ref.id))
    }

    @Test
    fun aNoticeThatHasExpiredIsNoRepeat() {
        save()
        phone.nowSeconds = AT_SECOND_MS / 1_000 + 259_201

        assertTrue(save() is NoticeEnd.Saved)
        assertEquals(2L, android.count("pdu"))
    }

    @Test
    fun aLookUpThatFailsInserts() {
        save()
        android.failsPictureQueries = true
        assertTrue(save() is NoticeEnd.Saved)

        android.failsPictureQueries = false
        phone.ready = false
        assertTrue(save() is NoticeEnd.Saved)
        assertEquals(3L, android.count("pdu"))
    }

    @Test
    fun aRefusedNoticeIsHeld() {
        android.refuses = true

        val end = save() as NoticeEnd.Held

        assertEquals(LAB_SENDER, end.sender)
        assertTrue(end.isReadable)
        val file = held.list().single()
        assertEquals(end.fileId, file.id)
        val message = file.message as HeldMessage.Notice
        assertArrayEquals(LAB_NOTICE, message.bytes)
        assertEquals(listOf<Any?>(true, 2, AT_MS), listOf(message.isReadable, message.subId, message.arrivedAtMs))
    }

    @Test
    fun aRepeatOfAHeldNoticeIsNotHeldAgain() {
        android.refuses = true
        save()

        assertEquals(NoticeEnd.Repeat, save(atMs = AT_MS + 5_000))
        android.refuses = false
        assertEquals(NoticeEnd.Repeat, save(atMs = AT_MS + 9_000))

        assertEquals(1, held.list().size)
        assertEquals(0L, android.count("pdu"))
    }

    @Test
    fun anotherSimOrAnotherIdIsNoRepeatOfAHeldNotice() {
        android.refuses = true
        save()
        val otherId = LAB_NOTICE.copyOf().also { it[4] = 'X'.code.toByte() }

        assertTrue(notices.save(LAB_NOTICE, 3, AT_MS + 1) is NoticeEnd.Held)
        assertTrue(save(otherId, AT_MS + 2) is NoticeEnd.Held)
        // With no SIM said, it may be the same one.
        assertEquals(NoticeEnd.Repeat, notices.save(LAB_NOTICE, null, AT_MS + 3))
        assertEquals(3, held.list().size)
    }

    @Test
    fun aHeldNoticeThatHasExpiredIsNoRepeat() {
        android.refuses = true
        save()

        assertTrue(save(atMs = AT_MS + 259_201_000) is NoticeEnd.Held)
    }

    @Test
    fun aHeldLookUpThatFailsOrIsNotWholeChangesNothing() {
        android.refuses = true
        save()
        val notWhole =
            object : HeldFiles by held {
                override fun isListWhole() = false
            }
        val failing =
            object : HeldFiles by held {
                override fun list() = error("made-up failure")
            }

        assertTrue(Notices({ store }, { notWhole }).save(LAB_NOTICE, 2, AT_MS + 1) is NoticeEnd.Held)
        assertTrue(Notices({ store }, { failing }).save(LAB_NOTICE, 2, AT_MS + 2) is NoticeEnd.Held)
        assertEquals(3, held.list().size)
    }

    @Test
    fun aHeldFileMarkedUnreadableIsNoFirstCopy() {
        android.refuses = true
        held.hold(HeldMessage.Notice(LAB_NOTICE, false, 2, AT_MS))

        assertTrue(save(atMs = AT_MS + 1) is NoticeEnd.Held)
        assertEquals(2, held.list().size)
    }

    @Test
    fun aHeldFileAlreadyStoredIsNoFirstCopy() {
        android.refuses = true
        val first = save() as NoticeEnd.Held
        held.markStored(first.fileId)

        assertTrue(save(atMs = AT_MS + 1) is NoticeEnd.Held)
    }

    @Test
    fun aNoticeThatCannotBeReadIsHeldAsItCame() {
        val end = save(UNREADABLE) as NoticeEnd.Held

        assertNull(end.sender)
        assertEquals(false, end.isReadable)
        assertArrayEquals(UNREADABLE, (held.list().single().message as HeldMessage.Notice).bytes)
        assertEquals(0L, android.count("pdu"))
    }

    @Test
    fun aStoreThatCannotEvenBeMadeHoldsTheNotice() {
        val broken = Notices({ error("made-up failure") }, { held })

        assertTrue(broken.save(LAB_NOTICE, 2, AT_MS) is NoticeEnd.Held)
    }

    @Test
    fun whatCannotBeHeldIsSaidToBeNotKept() {
        android.refuses = true
        val none = Notices({ store }, { error("made-up failure") })

        val end = none.save(LAB_NOTICE, 2, AT_MS) as NoticeEnd.NotKept
        val unread = none.save(UNREADABLE, 2, AT_MS) as NoticeEnd.NotKept

        assertEquals(LAB_SENDER, end.sender)
        assertEquals(listOf(true, false), listOf(end.isReadable, unread.isReadable))
    }

    @Test
    fun anErrorOfTheStoreDoesNotLoseTheNotice() {
        val failing =
            object : PictureStore by store {
                override fun insertNotice(
                    notice: com.itoolverse.sabsorted.data.store.Notice,
                    arrivedAtMs: Long,
                ): Long = throw OutOfMemoryError()
            }

        assertTrue(Notices({ failing }, { held }).save(LAB_NOTICE, 2, AT_MS) is NoticeEnd.Held)
    }

    @Test
    fun anotherPushMessageIsNotKeptAnywhere() {
        assertEquals(NoticeEnd.NotANotice, save(DELIVERY_REPORT))

        assertEquals(0L, android.count("pdu"))
        assertEquals(emptyList<Any>(), held.list())
    }

    @Test
    fun aHeldNoticeIsReadFoundAndInsertedForTheRetry() {
        assertNull(notices.read(HeldMessage.Notice(UNREADABLE, false, 2, AT_MS)))
        assertEquals(LAB_SENDER, notices.read(heldNotice())?.sender)

        assertEquals(emptyList<FoundRow>(), rows(heldNotice()))
        val id = notices.insert(heldNotice())
        val row = rows(heldNotice()).single()

        assertEquals(listOf<Any>(id, AT_SECOND_MS, false), listOf(row.id, row.dateMs, row.isSeen))
        assertTrue(notices.setSeen(id, row.dateMs))
        assertTrue(rows(heldNotice()).single().isSeen)
    }

    @Test
    fun findingTheRowOfAHeldNoticeGivesItTheSenderItLacks() {
        android.refusesAddresses = true
        val id = notices.insert(heldNotice())
        android.refusesAddresses = false

        rows(heldNotice())

        assertEquals(listOf("137 $LAB_SENDER 106"), android.addressesOf(id))
    }

    @Test
    fun aHeldNoticeThatCannotBeReadHasNoRowAndIsNotInserted() {
        val unreadable = HeldMessage.Notice(UNREADABLE, false, 2, AT_MS)

        assertEquals(StoreAnswer.Failed, notices.find(unreadable))
        assertEquals(0L, notices.insert(unreadable))
    }

    private fun rows(notice: HeldMessage.Notice) = (notices.find(notice) as StoreAnswer.Rows).value
}
