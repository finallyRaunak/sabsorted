package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val NUMBER = "+915550000001"

internal fun sms(
    address: String = NUMBER,
    body: String = "Made-up message.",
    dateMs: Long = 5_000,
    subId: Int? = 1,
) = OutgoingSms(address, body, dateMs, subId)

internal fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

internal fun <T> StoreAnswer<T>.value(): T = (this as StoreAnswer.Rows).value

/** What [SendStore] does, asked of the real one and of the fake alike. */
abstract class SendStoreContract {
    protected abstract val store: SendStore

    protected abstract fun boxOf(id: Long): MessageBox?

    protected abstract fun loseAccess()

    @Test
    fun anInsertedRowIsInTheFailedBoxAndIsFound() {
        val id = store.insertFailed(sms())

        assertTrue(id > 0)
        assertEquals(MessageBox.FAILED, boxOf(id))
        assertEquals(listOf(id), store.find(sms()).value())
    }

    @Test
    fun findTakesAddressTextDateAndSimExactly() {
        store.insertFailed(sms())

        val others =
            listOf(
                sms(address = "+915550000002"),
                sms(body = "Made-up message"),
                sms(dateMs = 5_001),
                sms(subId = 2),
                sms(subId = null),
            )
        others.forEach { assertEquals(emptyList<Long>(), store.find(it).value()) }
    }

    @Test
    fun findGivesEveryEqualRowInAnySentSideBox() {
        val first = store.insertFailed(sms())
        val second = store.insertFailed(sms())
        val third = store.insertFailed(sms())
        assertTrue(store.setBox(ref(first), 5_000, MessageBox.SENT))
        assertTrue(store.setBox(ref(second), 5_000, MessageBox.OUTBOX))

        assertEquals(listOf(first, second, third), store.find(sms()).value())
    }

    @Test
    fun emptyValuesAndNoSimAreMatched() {
        val empty = sms(address = "", body = "", subId = null)
        val id = store.insertFailed(empty)

        assertEquals(listOf(id), store.find(empty).value())
        assertTrue(store.delete(ref(id), empty).value())
        assertEquals(null, boxOf(id))
    }

    @Test
    fun setBoxChangesOnlyTheRowOfThatIdAndDate() {
        val id = store.insertFailed(sms())

        assertFalse(store.setBox(ref(id), 5_001, MessageBox.SENT))
        assertFalse(store.setBox(ref(id + 1), 5_000, MessageBox.SENT))
        assertFalse(store.setBox(MessageRef(MessageKind.MMS, id), 5_000, MessageBox.SENT))
        assertFalse(store.setBox(ref(id), 5_000, MessageBox.INBOX))
        assertEquals(MessageBox.FAILED, boxOf(id))
        assertTrue(store.setBox(ref(id), 5_000, MessageBox.OUTBOX))
        assertEquals(MessageBox.OUTBOX, boxOf(id))
    }

    @Test
    fun deleteLeavesARowOfTheSameIdThatIsAnotherMessage() {
        val id = store.insertFailed(sms())

        listOf(sms(address = "+915550000002"), sms(body = "Another."), sms(dateMs = 6_000)).forEach {
            // The message asked about is not at that id, so it counts as gone.
            assertTrue(store.delete(ref(id), it).value())
        }
        assertEquals(MessageBox.FAILED, boxOf(id))
        assertTrue(store.delete(ref(id), sms()).value())
        assertEquals(null, boxOf(id))
        assertTrue(store.delete(ref(id), sms()).value())
    }

    @Test
    fun outboxRowsAreThoseInTheOutboxAlone() {
        store.insertFailed(sms())
        val out = store.insertFailed(sms(dateMs = 6_000))
        store.setBox(ref(out), 6_000, MessageBox.OUTBOX)

        assertEquals(listOf(ref(out)), store.outboxRows().value())
    }

    @Test
    fun withoutAccessNothingIsWrittenAndItIsSaid() {
        val id = store.insertFailed(sms())
        loseAccess()

        assertEquals(0L, store.insertFailed(sms()))
        assertFalse(store.setBox(ref(id), 5_000, MessageBox.SENT))
        assertTrue(store.find(sms()) === StoreAnswer.NoAccess)
        assertTrue(store.delete(ref(id), sms()) === StoreAnswer.NoAccess)
        assertTrue(store.outboxRows() === StoreAnswer.NoAccess)
        assertEquals(MessageBox.FAILED, boxOf(id))
    }
}
