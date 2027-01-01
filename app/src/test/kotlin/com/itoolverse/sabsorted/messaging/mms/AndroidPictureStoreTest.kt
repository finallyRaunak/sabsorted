package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.fake.MadePhone
import com.itoolverse.sabsorted.messaging.fake.fakePictureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FROM = "+91 00000 12345"
private const val AT_MS = 1_800_000_000_789L
private const val AT_SECONDS = 1_800_000_000L

@Suppress("LongParameterList") // What a test varies.
private fun notice(
    transactionId: String = "T1",
    location: String = "http://mmsc.example/m/1",
    sender: String? = FROM,
    subId: Int? = 2,
    expiresAt: Long? = AT_SECONDS + 100,
    subject: String? = "नमस्ते 😀",
) = Notice(transactionId, location, sender, subject, subId, expiresAt, size = 4096)

private fun mmsRef(id: Long) = MessageRef(MessageKind.MMS, id)

class AndroidPictureStoreTest {
    private val android = FakeReceiveTables()
    private val phone = MadePhone()
    private val store = fakePictureStore(android, phone)

    private fun found(
        notice: Notice,
        arrivedAtMs: Long? = null,
    ) = (store.findNotice(notice, arrivedAtMs) as StoreAnswer.Rows).value

    private fun number(
        id: Long,
        column: String,
    ) = android.number(MessageKind.MMS, id, column)

    @Test
    fun aNoticeIsWrittenUnreadAndUnseenWithItsSender() {
        val id = store.insertNotice(notice(), AT_MS)

        val numbers = listOf("m_type", "msg_box", "date", "read", "seen", "sub_id", "exp", "m_size", "v", "sub_cs")
        assertEquals(
            listOf<Long?>(130, 1, AT_SECONDS, 0, 0, 2, AT_SECONDS + 100, 4096, 18, 106),
            numbers.map { number(id, it) },
        )
        assertEquals("T1", android.pictureText(id, "tr_id"))
        assertEquals("http://mmsc.example/m/1", android.pictureText(id, "ct_l"))
        // The store keeps a subject as its bytes read one to a character.
        assertEquals("नमस्ते 😀", String(android.pictureText(id, "sub")!!.toByteArray(Charsets.ISO_8859_1)))
        assertEquals(android.thread(FROM), number(id, "thread_id"))
        assertEquals(listOf("137 $FROM 106"), android.addressesOf(id))
    }

    @Test
    fun aNoticeWithNothingBesideWhatItMustHaveIsWritten() {
        val id = store.insertNotice(Notice("T1", "http://x.example/1", null, null, null, null, null), AT_MS)

        assertTrue(id > 0)
        assertEquals(emptyList<String>(), android.addressesOf(id))
    }

    @Test
    fun aRefusedNoticeGivesNoIdAndTheRoleIsNotAskedFirst() {
        android.refuses = true
        assertEquals(0L, store.insertNotice(notice(), AT_MS))

        android.refuses = false
        phone.ready = false
        assertTrue(store.insertNotice(notice(), AT_MS) > 0)
    }

    @Test
    fun aRowWhoseSenderCouldNotBeWrittenIsStillItsRow() {
        android.refusesAddresses = true

        val id = store.insertNotice(notice(), AT_MS)

        assertTrue(id > 0)
        assertEquals(emptyList<String>(), android.addressesOf(id))
    }

    @Test
    fun aRepeatIsKnownByTransactionIdLocationAndSimWhileNotExpired() {
        val id = store.insertNotice(notice(), AT_MS)

        assertEquals(listOf(id), found(notice()))
        assertEquals(listOf(id), found(notice(subId = null)))
        assertEquals(emptyList<Long>(), found(notice(transactionId = "T2")))
        assertEquals(emptyList<Long>(), found(notice(location = "http://mmsc.example/m/2")))
        assertEquals(emptyList<Long>(), found(notice(subId = 3)))
        phone.nowSeconds = AT_SECONDS + 101
        assertEquals(emptyList<Long>(), found(notice()))
    }

    @Test
    fun expiredRowsAreNotEvenReadByTheLookBeforeTheAlert() {
        repeat(3) { store.insertNotice(notice(expiresAt = AT_SECONDS - 1), AT_MS) }
        val waiting = store.insertNotice(notice(), AT_MS)
        android.pictureRowsGiven = 0

        assertEquals(listOf(waiting), found(notice()))
        assertEquals(1, android.pictureRowsGiven)
    }

    @Test
    fun aNoticeWithNoExpiryNeverRunsOut() {
        val id = store.insertNotice(notice(expiresAt = null), AT_MS)
        phone.nowSeconds = Int.MAX_VALUE.toLong()

        assertEquals(listOf(id), found(notice()))
    }

    @Test
    fun onlyANoticeIsARepeatOfOne() {
        android.addMms("m_type" to 132, "tr_id" to "T1", "ct_l" to "http://mmsc.example/m/1", "sub_id" to 2)

        assertEquals(emptyList<Long>(), found(notice()))
    }

    @Test
    fun aHeldNoticeIsFoundByItsSecondOfArrivalHoweverOld() {
        val id = store.insertNotice(notice(), AT_MS)
        phone.nowSeconds = AT_SECONDS + 1_000

        assertEquals(listOf(id), found(notice(), AT_MS - 500))
        assertEquals(emptyList<Long>(), found(notice(), AT_MS + 1_000))
    }

    @Test
    fun aLookUpThatCannotAnswerSaysSo() {
        phone.ready = false
        assertTrue(store.findNotice(notice()) === StoreAnswer.NoAccess)

        phone.ready = true
        android.failsPictureQueries = true
        assertTrue(store.findNotice(notice()) === StoreAnswer.Failed)
    }

    @Test
    fun aSenderIsAddedOnlyWhereThereIsNone() {
        android.refusesAddresses = true
        val id = store.insertNotice(notice(), AT_MS)
        android.refusesAddresses = false

        assertTrue(store.addSender(id, FROM))
        assertTrue(store.addSender(id, FROM))

        assertEquals(listOf("137 $FROM 106"), android.addressesOf(id))
    }

    @Test
    fun rowsLeftWithoutASenderGetTheOneOfTheirThread() {
        android.refusesAddresses = true
        val left = store.insertNotice(notice(), AT_MS)
        val nameless = store.insertNotice(notice(transactionId = "T2", sender = null), AT_MS)
        android.refusesAddresses = false
        val whole = store.insertNotice(notice(transactionId = "T3"), AT_MS)

        assertEquals(1, store.finishSenders())
        assertEquals(0, store.finishSenders())

        assertEquals(listOf("137 $FROM 106"), android.addressesOf(left))
        assertEquals(emptyList<String>(), android.addressesOf(nameless))
        assertEquals(1, android.addressesOf(whole).size)
    }

    @Test
    fun anotherAppsRowIsNeverGivenASender() {
        android.refusesAddresses = true
        android.creator = "com.example.other"
        val theirs = store.insertNotice(notice(), AT_MS)
        android.creator = null
        val unsaid = store.insertNotice(notice(transactionId = "T2"), AT_MS)
        android.creator = ""
        val empty = store.insertNotice(notice(transactionId = "T3"), AT_MS)
        android.refusesAddresses = false

        assertEquals(2, store.finishSenders())

        assertEquals(emptyList<String>(), android.addressesOf(theirs))
        assertEquals(listOf(1, 1), listOf(unsaid, empty).map { android.addressesOf(it).size })
    }

    @Test
    fun seenIsSetByIdAndDateTogether() {
        val id = store.insertNotice(notice(), AT_MS)

        assertFalse(store.isSeen(id))
        assertFalse(store.setSeen(mmsRef(id), AT_MS + 1_000, true))
        assertTrue(store.setSeen(mmsRef(id), AT_SECONDS * 1_000, true))

        assertTrue(store.isSeen(id))
        assertEquals(0L, number(id, "read"))
    }

    @Test
    fun aNoticePrintsNothingOfItself() {
        val printed = "${notice()}"

        listOf("T1", "mmsc", "12345", "नमस्ते").forEach { assertFalse(it, it in printed) }
    }

    // Android keeps it as it keeps a subject: the bytes, read one to a character.
    @Test
    fun aFetchedMessageIsFoundByATransactionIdAboveAscii() {
        val id = "T\u00e91"
        val kept = String(id.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        val location = "http://mmsc.example/m/1"
        val row =
            android.addMms(
                "m_type" to 132,
                "date" to AT_MS / 1_000,
                "retr_txt" to kept,
                "ct_l" to location,
                "sub_id" to 2,
            )

        val answer = store.findArrived(notice(transactionId = id), AT_MS)
        assertEquals(listOf(row), (answer as StoreAnswer.Rows).value)
    }
}
