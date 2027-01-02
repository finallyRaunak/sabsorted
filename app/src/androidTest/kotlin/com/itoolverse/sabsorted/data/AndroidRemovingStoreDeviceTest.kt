package com.itoolverse.sabsorted.data

import android.content.ContentValues
import android.provider.Telephony
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidRemovingStore
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.data.store.RowGuard
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Dates in 2003, apart from what else the emulator holds and from the other store tests.
private const val BASE_MS = 1_042_000_000_000L
private const val LINE = "Made-up line."

/**
 * The delete for good against Android's own provider. Every row made here is removed by its id and date, and no
 * other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidRemovingStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver

    // The rule gives the role for the whole of each test.
    private val access =
        object : SmsAccess {
            override fun isReady() = true
        }
    private val store = AndroidRemovingStore(context, access)
    private val madeSms = mutableListOf<Pair<Long, Long>>()
    private val madeMms = mutableListOf<Pair<Long, Long>>()

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        madeSms.forEach { (id, date) -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date=$date", null) }
        madeMms.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    /** The message as the store holds it, which is what a delete is asked with. */
    private fun sms(
        address: String?,
        body: String,
        dateMs: Long = BASE_MS,
    ): StoredMessage {
        val values =
            ContentValues().apply {
                address?.let { put("address", it) } ?: putNull("address")
                put("body", body)
                put("date", dateMs)
            }
        val uri = checkNotNull(resolver.insert("content://sms/inbox".toUri(), values)) { "insert refused" }
        val id = checkNotNull(uri.lastPathSegment).toLong()
        madeSms += id to dateMs
        val (storedAddress, storedBody) =
            checkNotNull(resolver.query(uri, arrayOf("address", "body"), null, null, null)).use {
                assertTrue(it.moveToFirst())
                it.getString(0) to it.getString(1).orEmpty()
            }
        return smsAt(id, storedAddress, storedBody, dateMs)
    }

    private fun smsAt(
        id: Long,
        address: String?,
        body: String,
        dateMs: Long,
    ) = StoredMessage(
        MessageRef(MessageKind.SMS, id),
        MessageBox.INBOX,
        listOfNotNull(address?.let { Party(PartyRole.FROM, it) }),
        body,
        dateMs,
        null,
        false,
        null,
        null,
    )

    private fun isThere(message: StoredMessage): Boolean {
        val kind = if (message.ref.kind == MessageKind.SMS) "sms" else "mms"
        val uri = "content://$kind".toUri()
        return checkNotNull(resolver.query(uri, arrayOf("_id"), "_id=${message.ref.id}", null, null))
            .use { it.count == 1 }
    }

    private fun delete(
        message: StoredMessage,
        guard: RowGuard = RowGuard(),
    ) = runBlocking { store.delete(message, guard) }

    @Test
    fun wrongTextDateOrAddressDeletesNothing() {
        val message = sms(phoneSender(1), LINE)
        val id = message.ref.id

        assertFalse(delete(smsAt(id, phoneSender(1), "Another line.", BASE_MS)))
        assertFalse(delete(smsAt(id, phoneSender(1), "made-up line.", BASE_MS)))
        assertFalse(delete(smsAt(id, phoneSender(1), LINE, BASE_MS + 1)))
        assertFalse(delete(smsAt(id, phoneSender(2), LINE, BASE_MS)))
        assertFalse(delete(smsAt(id, null, LINE, BASE_MS)))
        assertFalse(delete(smsAt(id, phoneSender(1), "", BASE_MS)))
        assertTrue(isThere(message))

        assertTrue(delete(message))
        assertFalse(isThere(message))
    }

    @Test
    fun oneRowGoesAndItsTwinStays() {
        val chosen = sms(phoneSender(1), LINE)
        val twin = sms(phoneSender(1), LINE)

        assertTrue(delete(chosen))

        assertFalse(isThere(chosen))
        assertTrue(isThere(twin))
        assertFalse("gone already", delete(chosen))
    }

    @Test
    fun aMissingOrEmptyAddressAndAnEmptyTextAreFound() {
        listOf(null to LINE, "" to LINE, phoneSender(1) to "").forEachIndexed { index, (address, body) ->
            val message = sms(address, body, BASE_MS + index)

            assertTrue("case $index", delete(message))
            assertFalse("case $index", isThere(message))
        }
    }

    @Test
    fun aQuoteAZeroByteAndALongTextAreFound() {
        val texts = listOf("It's \"made up\" ?=' OR 1=1 --", "before\u0000after", "नमस्ते ".repeat(20_000))
        texts.forEachIndexed { index, body ->
            val message = sms(phoneSender(1), body, BASE_MS + 100 + index)

            assertTrue("case $index", delete(message))
            assertFalse("case $index", isThere(message))
        }
    }

    @Test
    fun aPictureNoticeIsTakenOnlyWithItsTransactionId() {
        val pictures = AndroidPictureStore(context, AndroidPhoneFacts(context))
        val atMs = BASE_MS + 200_000
        val id =
            pictures.insertNotice(
                Notice("made-up-remove", "http://mmsc.invalid/1", phoneSender(2), null, null, null, 1),
                atMs,
            )
        assertTrue("The store refused a notice", id > 0)
        madeMms += id to atMs / 1_000
        val message =
            StoredMessage(
                MessageRef(MessageKind.MMS, id),
                MessageBox.INBOX,
                listOf(Party(PartyRole.FROM, phoneSender(2))),
                "",
                atMs,
                null,
                false,
                null,
                null,
            )
        val guard = checkNotNull(runBlocking { store.guard(message.ref) })
        assertEquals("made-up-remove", guard.values["tr_id"])

        listOf("tr_id", "ct_l", "m_type", "msg_box", "m_id").forEach { column ->
            assertFalse(column, delete(message, RowGuard(guard.values + (column to "9"))))
        }
        assertTrue(isThere(message))

        assertTrue(delete(message, guard))
        assertFalse(isThere(message))
    }
}
