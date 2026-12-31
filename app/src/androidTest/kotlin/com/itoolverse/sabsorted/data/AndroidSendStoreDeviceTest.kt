package com.itoolverse.sabsorted.data

import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.AndroidSendStore
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.lab.WithoutSmsRole
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Dates in 2001, apart from what else the emulator holds and from what the other store tests make.
private const val BASE_MS = 990_000_000_000L
private const val TEXT = "Made-up message to send. यह बनावटी है।"

private val COLUMNS = arrayOf("address", "body", "date", "type", "read", "seen", "sub_id")

/** The writes of sending against Android's own provider. Every row made here is removed by its id and date. */
@RunWith(AndroidJUnit4::class)
class AndroidSendStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = AndroidSendStore(context, AndroidPhoneFacts(context))
    private val made = mutableListOf<Pair<Long, Long>>()

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        made.forEach { (id, date) -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    @Test
    fun anInsertedRowHoldsEveryValue() {
        val sim = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }
        val message = message(BASE_MS, subId = sim)

        val id = insert(message)

        val expected = listOf(message.address, TEXT, "$BASE_MS", "5", "1", "1", "${sim ?: -1}")
        assertEquals(expected, row(id))
        assertEquals(listOf(id), store.find(message).rows())
    }

    @Test
    fun noSimStaysNoSimAndIsFound() {
        val message = message(BASE_MS + 1, subId = null)

        val id = insert(message)

        assertEquals("-1", row(id)?.last())
        assertEquals(listOf(id), store.find(message).rows())
    }

    @Test
    fun theBoxGoesToOutboxAndSent() {
        val message = message(BASE_MS + 2)
        val id = insert(message)
        val ref = MessageRef(MessageKind.SMS, id)

        assertFalse(store.setBox(ref, message(BASE_MS + 2, body = "Another."), MessageBox.OUTBOX))
        assertTrue(store.setBox(ref, message, MessageBox.OUTBOX))
        assertEquals("4", row(id)?.get(3))
        assertTrue(store.outboxRows().rows().any { it.ref == ref && it.dateMs == message.dateMs })
        assertTrue(store.setBox(ref, message, MessageBox.SENT))
        assertEquals("2", row(id)?.get(3))
        assertEquals(listOf(id), store.find(message).rows())
    }

    @Test
    fun theBoxChangeWritesTheSimWhereOneIsGiven() {
        val sim = SubscriptionManager.getDefaultSmsSubscriptionId()
        assumeTrue("The phone names no SIM for SMS", sim >= 0)
        val message = message(BASE_MS + 7, subId = null)
        val id = insert(message)
        val ref = MessageRef(MessageKind.SMS, id)

        assertTrue(store.setBox(ref, message, MessageBox.OUTBOX, sim))

        assertEquals("$sim", row(id)?.last())
        assertEquals(listOf(id), store.find(message(BASE_MS + 7, subId = sim)).rows())
        assertTrue(store.setBox(ref, message, MessageBox.FAILED))
        assertEquals("$sim", row(id)?.last())
    }

    @Test
    fun deleteRemovesThatMessageAloneAndNoOtherWithTheSameText() {
        val message = message(BASE_MS + 3)
        val other = message(BASE_MS + 4)
        val id = insert(message)
        val otherId = insert(other)
        val kept = row(otherId)

        // The other row's id with this message's values: it is not at that id, and nothing is removed.
        assertTrue(store.delete(MessageRef(MessageKind.SMS, otherId), message).rows())
        assertEquals(kept, row(otherId))
        assertTrue(store.delete(MessageRef(MessageKind.SMS, id), message).rows())

        assertEquals(null, row(id))
        assertEquals(kept, row(otherId))
    }

    @Test
    fun emptyTextIsFoundAndDeleted() {
        val message = message(BASE_MS + 5, body = "")
        val id = insert(message)

        assertEquals(listOf(id), store.find(message).rows())
        assertTrue(store.delete(MessageRef(MessageKind.SMS, id), message).rows())
        assertEquals(null, row(id))
    }

    @Test
    @WithoutSmsRole
    fun withoutTheRoleNothingIsWritten() {
        assumeTrue(!AndroidPhoneFacts(context).isReady())
        val message = message(BASE_MS + 6)
        // Past the app's own check, so that what Android answers to such an insert is seen.
        val unchecked =
            AndroidSendStore(
                context,
                object : SmsAccess {
                    override fun isReady() = true
                },
            )

        assertEquals(0L, store.insertFailed(message))
        assertEquals(0L, unchecked.insertFailed(message))
        assertEquals(emptyList<Long>(), unchecked.find(message).rows())
    }

    private fun message(
        dateMs: Long,
        body: String = TEXT,
        subId: Int? = null,
    ) = OutgoingSms(phoneSender(1), body, dateMs, subId)

    private fun insert(message: OutgoingSms): Long {
        val id = store.insertFailed(message)
        assertTrue("The store refused a row", id > 0)
        made += id to message.dateMs
        return id
    }

    private fun row(id: Long): List<String?>? =
        resolver.query(Telephony.Sms.CONTENT_URI, COLUMNS, "_id=$id", null, null)!!.use { cursor ->
            if (cursor.moveToFirst()) List(COLUMNS.size) { cursor.getString(it) } else null
        }

    private fun <T> StoreAnswer<T>.rows(): T = (this as StoreAnswer.Rows).value
}
