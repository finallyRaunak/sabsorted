package com.itoolverse.sabsorted.data

import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.subjectOf
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Dates in 2002, apart from what else the emulator holds and from the other store tests.
private const val BASE_MS = 1_021_000_000_000L
private const val SECOND = 1_000L
private const val SUBJECT = "नमस्ते 😀"

/**
 * The picture store against Android's own provider. Every row made here is removed by its id and date, and no
 * other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidPictureStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = AndroidPictureStore(context, AndroidPhoneFacts(context))
    private val made = mutableListOf<Pair<Long, Long>>()

    // Android may refuse a row for a SIM it does not have, so the emulator's own is named, or none.
    private val sim = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        made.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    @Test
    fun aNoticeReadsBackWithItsSender() {
        val id = saved(notice("device-1"), BASE_MS + 123)

        val columns = arrayOf("m_type", "msg_box", "date", "read", "seen", "tr_id", "ct_l", "m_size", "sub", "sub_cs")
        val row = read("content://mms/$id", columns).single()
        val numbers = listOf("130", "1", "${BASE_MS / SECOND}", "0", "0")

        assertEquals(numbers + listOf("device-1", "http://mmsc.invalid/1", "4096"), row.take(8))
        assertEquals(SUBJECT, subjectOf(row[8], row[9]?.toLong()))
        assertEquals(listOf(listOf(phoneSender(2), "137")), read("content://mms/$id/addr", arrayOf("address", "type")))
    }

    @Test
    fun aNoticeIsFoundAgainAndMarkedSeen() {
        val date = BASE_MS + 10 * SECOND
        val id = saved(notice("device-2"), date)

        assertEquals(listOf(id), found(notice("device-2"), date))
        assertEquals(listOf(id), found(notice("device-2"), null))
        assertEquals(emptyList<Long>(), found(notice("device-x"), date))
        assertTrue(store.setSeen(MessageRef(MessageKind.MMS, id), date, true))
        assertTrue(store.isSeen(id))
    }

    @Test
    fun aRowLeftWithNoSenderGetsItFromItsThread() {
        val id = saved(notice("device-3"), BASE_MS + 20 * SECOND)
        // As a process that ended between the two writes leaves it.
        resolver.delete("content://mms/$id/addr".toUri(), null, null)
        assertEquals(emptyList<List<String?>>(), read("content://mms/$id/addr", arrayOf("address")))

        assertTrue(store.finishSenders() >= 1)

        assertEquals(listOf(listOf(phoneSender(2))), read("content://mms/$id/addr", arrayOf("address")))
    }

    private fun notice(transactionId: String) =
        Notice(transactionId, "http://mmsc.invalid/1", phoneSender(2), SUBJECT, sim, null, 4096)

    private fun saved(
        notice: Notice,
        atMs: Long,
    ): Long {
        val id = store.insertNotice(notice, atMs)
        assertTrue("The store refused a notice", id > 0)
        made += id to atMs / SECOND
        return id
    }

    private fun found(
        notice: Notice,
        atMs: Long?,
    ): List<Long> {
        val answer = store.findNotice(notice, atMs)
        assertTrue("the store gave no rows", answer is StoreAnswer.Rows)
        return (answer as StoreAnswer.Rows).value
    }

    private fun read(
        uri: String,
        columns: Array<String>,
    ): List<List<String?>> =
        checkNotNull(resolver.query(uri.toUri(), columns, null, null, null)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(columns.indices.map { cursor.getString(it) }) }
        }
}
