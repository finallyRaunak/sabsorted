package com.itoolverse.sabsorted.data

import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.lab.WithoutSmsRole
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEXT = "Made-up receive test.\nIt's on two lines."

// Dates in 2002, apart from what else the emulator holds and from the other store test.
private const val BASE_MS = 1_020_000_000_000L
private const val SECOND = 1_000L
private const val NOTICE = 130

/**
 * The receive path's store against Android's own provider. Every row made here is removed by its id and date,
 * and no other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidReceiveStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = AndroidReceiveStore(context, AndroidPhoneFacts(context))
    private val madeSms = mutableListOf<Pair<Long, Long>>()
    private val madeMms = mutableListOf<Pair<Long, Long>>()

    // Android may refuse a row for a SIM it does not have, so the emulator's own is named, or none.
    private val sim = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        madeSms.forEach { (id, date) -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date=$date", null) }
        madeMms.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    @Test
    fun aSavedSmsReadsBackWithEveryColumn() {
        val date = BASE_MS + 123
        val id = saved(sms(date))
        val columns = arrayOf("address", "body", "date", "date_sent", "sub_id", "read", "seen", "type", "creator")

        val row =
            checkNotNull(resolver.query(Telephony.Sms.CONTENT_URI, columns, "_id=$id", null, null)).use { cursor ->
                assertTrue(cursor.moveToFirst())
                columns.indices.associate { columns[it] to cursor.getString(it) }
            }

        val times = listOf("$date", "${date - SECOND}")
        val flags = listOf("${sim ?: -1}", "0", "0", "1")
        assertEquals(
            listOf(phoneSender(1), TEXT) + times + flags + context.packageName,
            columns.map { row[it] },
        )
        assertEquals(context.packageName, store.creatorOf(smsRef(id)))
    }

    @Test
    @WithoutSmsRole
    fun withoutTheRoleNothingIsSaved() {
        assumeTrue(!AndroidPhoneFacts(context).isReady())

        assertEquals(0L, store.insert(sms(BASE_MS)))
        assertTrue(store.findSms(sms(BASE_MS), BASE_MS) === StoreAnswer.NoAccess)
        assertTrue(store.unseen(MessageKind.SMS, BASE_MS) === StoreAnswer.NoAccess)
        assertFalse(store.setSeen(smsRef(1), BASE_MS, true))
    }

    @Test
    fun setSeenHitsOnlyTheIdAndDateTogetherAndLeavesReadAlone() {
        val date = BASE_MS + 10 * SECOND
        val id = saved(sms(date))
        val picture = mms(date)

        assertFalse(store.setSeen(smsRef(id), date + 1, true))
        assertFalse(store.setSeen(mmsRef(picture), date + SECOND, true))
        assertEquals(0 to 0, seenAndRead(Telephony.Sms.CONTENT_URI, id))
        assertEquals(0 to 0, seenAndRead(Telephony.Mms.CONTENT_URI, picture))

        assertTrue(store.setSeen(smsRef(id), date, true))
        assertTrue(store.setSeen(mmsRef(picture), date, true))
        assertEquals(1 to 0, seenAndRead(Telephony.Sms.CONTENT_URI, id))
        assertEquals(1 to 0, seenAndRead(Telephony.Mms.CONTENT_URI, picture))

        assertTrue(store.setSeen(smsRef(id), date, false))
        assertEquals(0 to 0, seenAndRead(Telephony.Sms.CONTENT_URI, id))
    }

    @Test
    fun aSavedSmsIsFoundAgainByWhatItSays() {
        val date = BASE_MS + 20 * SECOND
        val message = sms(date)
        val id = saved(message)
        // Android did not say the SIM, so it fills one in, or none.
        val noSim = sms(date + 1, sentAtMs = null, subId = null)
        val other = saved(noSim)

        val found = found(message, date)

        assertEquals(listOf(id), found.map { it.id })
        assertEquals(listOf(date), found.map { it.dateMs })
        assertEquals(listOf(false), found.map { it.isSeen })
        assertEquals(listOf(other), found(noSim, date).map { it.id })
        assertEquals(emptyList<Long>(), found(message, date + SECOND).map { it.id })
        assertEquals(emptyList<Long>(), found(sms(date, subId = (sim ?: 0) + 1), date).map { it.id })
    }

    @Test
    fun unseenGivesRowsByEitherTimeOrByTheirId() {
        val date = BASE_MS + 30 * SECOND
        val before = saved(sms(date - 20 * SECOND, sentAtMs = null))
        val id = saved(sms(date))
        val oldPicture = mms(date - 20 * SECOND)
        val picture = mms(date)
        val notice = mms(date, type = NOTICE)

        val sms = unseen(MessageKind.SMS, date)
        val pictures = unseen(MessageKind.MMS, date + SECOND - 1)

        val row = sms.single { it.ref == smsRef(id) }
        assertEquals(listOf(phoneSender(1), TEXT), listOf(row.sender, row.body))
        assertEquals(listOf<Any?>(date, date - SECOND), listOf(row.dateMs, row.sentMs))
        assertFalse(sms.any { it.ref == smsRef(before) })
        assertTrue(pictures.map { it.ref }.containsAll(listOf(mmsRef(picture), mmsRef(notice))))
        assertFalse(pictures.any { it.ref == mmsRef(oldPicture) })
        val pictureRow = pictures.single { it.ref == mmsRef(picture) }
        assertEquals(date, pictureRow.dateMs)
        assertEquals(phoneSender(2), pictureRow.sender)
        assertNull(pictureRow.body)
        assertTrue(unseen(MessageKind.SMS, date + SECOND, before - 1).any { it.ref == smsRef(before) })
        assertTrue(unseen(MessageKind.MMS, date + SECOND, oldPicture - 1).any { it.ref == mmsRef(oldPicture) })
    }

    @Test
    fun theSameSmsAgainIsARepeatOnceTheFirstIsSeen() {
        val date = BASE_MS + 40 * SECOND
        val message = sms(date)
        val first = saved(message)
        val second = saved(message)

        assertFalse(store.isRepeat(smsRef(second), message))
        assertTrue(store.setSeen(smsRef(first), date, true))
        assertTrue(store.isRepeat(smsRef(second), message))
        assertFalse(store.isRepeat(smsRef(first), message))
    }

    private fun sms(
        date: Long,
        sentAtMs: Long? = date - SECOND,
        subId: Int? = sim,
    ) = NewSms(phoneSender(1), TEXT, date, sentAtMs, subId)

    private fun saved(sms: NewSms): Long {
        val id = store.insert(sms)
        assertTrue("The store refused a message", id > 0)
        madeSms += id to sms.arrivedAtMs
        return id
    }

    /** An unseen and unread picture message in the inbox, from a made-up number. */
    private fun mms(
        dateMs: Long,
        type: Int = 132,
    ): Long {
        val values =
            ContentValues().apply {
                put("m_type", type)
                put("date", dateMs / SECOND)
                put("read", 0)
                put("seen", 0)
            }
        val id = inserted("content://mms/inbox".toUri(), values)
        assertTrue("The store refused a picture message", id > 0)
        madeMms += id to dateMs / SECOND
        val from =
            ContentValues().apply {
                put("address", phoneSender(2))
                put("type", 137)
                put("charset", 106)
            }
        assertTrue("address", inserted("content://mms/$id/addr".toUri(), from) > 0)
        return id
    }

    private fun inserted(
        uri: Uri,
        values: ContentValues,
    ): Long = resolver.insert(uri, values)?.lastPathSegment?.toLongOrNull() ?: 0

    private fun seenAndRead(
        uri: Uri,
        id: Long,
    ): Pair<Int, Int> =
        checkNotNull(resolver.query(uri, arrayOf("seen", "read"), "_id=$id", null, null)).use {
            assertTrue(it.moveToFirst())
            it.getInt(0) to it.getInt(1)
        }

    private fun found(
        sms: NewSms,
        sinceMs: Long,
    ) = store.findSms(sms, sinceMs).rows()

    private fun unseen(
        kind: MessageKind,
        sinceMs: Long,
        aboveId: Long? = null,
    ): List<UnseenRow> = store.unseen(kind, sinceMs, aboveId).rows()

    private fun <T> StoreAnswer<T>.rows(): T {
        assertTrue("the store gave no rows", this is StoreAnswer.Rows)
        return (this as StoreAnswer.Rows<T>).value
    }

    private fun smsRef(id: Long) = MessageRef(MessageKind.SMS, id)

    private fun mmsRef(id: Long) = MessageRef(MessageKind.MMS, id)
}
