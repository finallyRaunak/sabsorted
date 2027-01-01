package com.itoolverse.sabsorted.data

import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.store.AndroidFetchedStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.NoticeOrigin
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.WrittenRow
import com.itoolverse.sabsorted.data.store.subjectOf
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.messaging.mms.fetchedParts
import com.itoolverse.sabsorted.messaging.mms.pdu.MmsPart
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

// Dates in 2002, apart from what else the emulator holds and from the other store tests.
private const val BASE_SECONDS = 1_022_000_000L
private const val SUBJECT = "नमस्ते 😀"
private const val TEXT = "Made up, नमस्ते"
private val PICTURE = ByteArray(20_000) { it.toByte() }

/**
 * The writing of a fetched message against Android's own provider. Every row made here is removed by its id and
 * date, and no other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidFetchedStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver

    // The rule gives the role for the whole of each test.
    private val store =
        AndroidFetchedStore(
            context,
            object : SmsAccess {
                override fun isReady() = true
            },
        )
    private val made = mutableListOf<Pair<Long, Long>>()

    private val sim = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        made.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    private fun content(
        dateSeconds: Long,
        origin: NoticeOrigin? = null,
    ) = FetchedContent(
        origin = origin,
        sender = phoneSender(2),
        to = listOf(phoneSender(3)),
        cc = emptyList(),
        subject = SUBJECT,
        dateSeconds = dateSeconds,
        sentAtSeconds = dateSeconds - 5,
        subId = sim,
        parts =
            listOf(
                FetchedPart("text/plain", TEXT.toByteArray(), TEXT, name = "a.txt"),
                FetchedPart("image/jpeg", PICTURE, null, contentId = "<b>"),
            ),
        chat = setOf(phoneSender(2)),
    )

    private fun draft(
        content: FetchedContent,
        writeId: String,
    ): Long {
        val id = store.insertDraft(content, writeId)
        assertTrue("The store refused a draft", id > 0)
        made += id to content.dateSeconds
        return id
    }

    private fun written(writeId: String) = (store.written(writeId) as StoreAnswer.Rows).value

    @Test
    fun aDraftIsFilledAndMovesToTheInboxUnread() {
        listOf(true, false).forEachIndexed { index, seen ->
            val content = content(BASE_SECONDS + index)
            val writeId = "w" + UUID.randomUUID()
            val id = draft(content, writeId)

            assertEquals(listOf(WrittenRow(id, false)), written(writeId))
            assertTrue("parts refused", store.fill(id, content))
            assertTrue("not read back whole", store.isWhole(id, content))
            assertTrue("not moved", store.moveToInbox(id, writeId, seen))

            assertEquals(listOf(WrittenRow(id, true)), written(writeId))
            val columns = arrayOf("msg_box", "read", "seen", "m_type", "date", "sub", "sub_cs", "thread_id")
            val row = read("content://mms/$id", columns).single()
            val flags = listOf("1", "0", if (seen) "1" else "0", "132", "${content.dateSeconds}")
            assertEquals(flags, row.take(5))
            assertEquals(SUBJECT, subjectOf(row[5], row[6]?.toLong()))
            assertTrue("no thread", row[7]!!.toLong() > 0)
            val parts = read("content://mms/$id/part", arrayOf("ct", "text"))
            assertEquals(listOf("image/jpeg", "text/plain"), parts.map { it[0]!! }.sorted())
            assertEquals(TEXT, parts.single { it[0] == "text/plain" }[1])
        }
    }

    // What a second announcement of the notice looks for. Not `resp_txt`: Android's own reader throws on it.
    @Test
    fun whatTheNoticeSaidReadsBackFromTheRow() {
        val origin = NoticeOrigin("T-made-up", "http://mms.example/made-up")
        val id = draft(content(BASE_SECONDS + 40, origin), "w-origin")

        val row = read("content://mms/$id", arrayOf("ct_l", "retr_txt", "retr_txt_cs", "resp_txt")).single()

        assertEquals(listOf(origin.contentLocation, origin.transactionId, "106", null), row.toList())
    }

    @Test
    fun namesAndTextsFromTheNetworkThatAndroidWouldRefuseAreTaken() {
        val long = "क".repeat(100) + ".jpg"
        val text = "a".repeat(600_000)
        val parts =
            fetchedParts(
                listOf(
                    MmsPart("image/jpeg", PICTURE, null, long, null, long),
                    MmsPart("image/jpeg", PICTURE, null, "a/b.jpg", null, null),
                    MmsPart("text/plain", text.toByteArray(), 106, "note.txt", null, null),
                    MmsPart("text/html", text.toByteArray(), 106, "page.html", null, null),
                ),
            )
        val content =
            FetchedContent(
                sender = phoneSender(2),
                to = listOf(phoneSender(3)),
                cc = emptyList(),
                subject = null,
                dateSeconds = BASE_SECONDS + 30,
                sentAtSeconds = null,
                subId = sim,
                parts = parts,
                chat = setOf(phoneSender(2)),
            )
        val id = draft(content, "w-names")

        assertTrue("parts refused", store.fill(id, content))
        assertTrue("not read back whole", store.isWhole(id, content))
        val stored = read("content://mms/$id/part", arrayOf("ct", "cl"))
        assertEquals(6, stored.size)
        assertTrue(stored.any { it[1] == "b.jpg" })
        assertTrue(stored.any { it[0] == "application/octet-stream" && it[1] == "full-text-2.txt" })
    }

    @Test
    fun aDraftIsRemovedAndAMessageInTheInboxIsNot() {
        val content = content(BASE_SECONDS + 10)
        val kept = draft(content, "w-kept")
        store.moveToInbox(kept, "w-kept", false)
        val removed = draft(content, "w-removed")

        assertTrue(store.deleteDraft(removed, "w-removed"))
        store.deleteDraft(kept, "w-kept")

        assertEquals(emptyList<WrittenRow>(), written("w-removed"))
        assertEquals(listOf(WrittenRow(kept, true)), written("w-kept"))
    }

    @Test
    fun aNoticeIsListedAndDeletedByWhatItIs() {
        val pictures = AndroidPictureStore(context, AndroidPhoneFacts(context))
        val atSeconds = BASE_SECONDS + 20
        val id =
            pictures.insertNotice(
                Notice("device-fetch", "http://mmsc.invalid/1", phoneSender(2), null, sim, null, 1),
                atSeconds * 1_000,
            )
        assertTrue("The store refused a notice", id > 0)
        made += id to atSeconds
        val notice = (store.notices() as StoreAnswer.Rows).value.single { it.id == id }
        assertEquals(phoneSender(2), notice.sender)
        assertEquals("device-fetch", notice.transactionId)

        assertTrue(store.deleteNotice(notice))

        assertFalse((store.notices() as StoreAnswer.Rows).value.any { it.id == id })
    }

    private fun read(
        uri: String,
        columns: Array<String>,
    ): List<List<String?>> =
        checkNotNull(resolver.query(uri.toUri(), columns, null, null, null)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(columns.indices.map { cursor.getString(it) }) }
        }
}
