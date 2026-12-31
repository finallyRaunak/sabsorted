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

    /** A draft as another app leaves it. */
    protected abstract fun leaveDraft(sms: OutgoingSms): Long

    /** The next insert writes its row and then fails. */
    protected abstract fun loseTheInsertAnswer()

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
        assertTrue(store.setBox(ref(first), sms(), MessageBox.SENT))
        assertTrue(store.setBox(ref(second), sms(), MessageBox.OUTBOX))

        assertEquals(listOf(first, second, third), store.find(sms()).value())
    }

    @Test
    fun findOnAnySimTakesTheOtherThreeExactly() {
        val first = store.insertFailed(sms(subId = 1))
        val second = store.insertFailed(sms(subId = 2))
        val third = store.insertFailed(sms(subId = null))

        assertEquals(listOf(first, second, third), store.findOnAnySim(sms(subId = 2)).value())
        listOf(sms(address = "+910000000009"), sms(body = "other"), sms(dateMs = 1)).forEach {
            assertEquals(emptyList<Long>(), store.findOnAnySim(it).value())
        }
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
    fun setBoxChangesOnlyTheRowOfThatIdAndMessage() {
        val id = store.insertFailed(sms())

        val others = listOf(sms(address = "+915550000002"), sms(body = "Another."), sms(dateMs = 5_001))
        others.forEach { assertFalse(store.setBox(ref(id), it, MessageBox.SENT)) }
        assertFalse(store.setBox(ref(id + 1), sms(), MessageBox.SENT))
        assertFalse(store.setBox(MessageRef(MessageKind.MMS, id), sms(), MessageBox.SENT))
        assertFalse(store.setBox(ref(id), sms(), MessageBox.INBOX))
        assertEquals(MessageBox.FAILED, boxOf(id))
        assertTrue(store.setBox(ref(id), sms(), MessageBox.OUTBOX))
        assertEquals(MessageBox.OUTBOX, boxOf(id))
    }

    @Test
    fun setBoxWritesTheSimOnlyWhereOneIsGiven() {
        val id = store.insertFailed(sms())

        assertTrue(store.setBox(ref(id), sms(), MessageBox.OUTBOX, subId = 2))

        assertEquals(listOf(id), store.find(sms(subId = 2)).value())
        assertTrue(store.setBox(ref(id), sms(), MessageBox.SENT))
        assertEquals(listOf(id), store.find(sms(subId = 2)).value())
    }

    @Test
    fun anIdUsedAgainAtTheSameDateIsLeftAlone() {
        val id = store.insertFailed(sms())
        assertTrue(store.delete(ref(id), sms()).value())
        val other = sms(address = "+915550000002", body = "Another.")
        assertEquals(id, store.insertFailed(other))

        assertFalse(store.setBox(ref(id), sms(), MessageBox.SENT))
        assertEquals(MessageBox.FAILED, boxOf(id))
    }

    @Test
    fun anInsertThatFailsAfterTheRowWasWrittenGivesZeroAndTheRowIsFound() {
        loseTheInsertAnswer()

        assertEquals(0L, store.insertFailed(sms()))
        assertEquals(1, store.find(sms()).value().size)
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
        store.setBox(ref(out), sms(dateMs = 6_000), MessageBox.OUTBOX)

        assertEquals(listOf(ref(out) to 6_000L), store.outboxRows().value().map { it.ref to it.dateMs })
    }

    @Test
    fun draftsAreThoseInTheDraftBoxAlone() {
        store.insertFailed(sms())
        val draft = leaveDraft(sms(body = "Unfinished.", dateMs = 7_000, subId = null))

        val read = store.drafts().value().single()

        assertEquals(draft, read.id)
        assertEquals(NUMBER, read.address)
        assertEquals("Unfinished.", read.body)
        assertEquals(7_000L, read.dateMs)
        assertEquals(null, read.subId)
    }

    @Test
    fun aDraftIsDeletedOnlyWhileItIsThatDraft() {
        val draft = leaveDraft(sms())
        val sent = store.insertFailed(sms())

        assertTrue(store.deleteDraft(ref(draft), sms(body = "Another.")).value())
        assertEquals(MessageBox.DRAFT, boxOf(draft))
        // The same message no longer a draft is a message, and stays.
        assertTrue(store.deleteDraft(ref(sent), sms()).value())
        assertEquals(MessageBox.FAILED, boxOf(sent))
        assertTrue(store.deleteDraft(ref(draft), sms()).value())
        assertEquals(null, boxOf(draft))
    }

    @Test
    fun withoutAccessNothingIsWrittenAndItIsSaid() {
        val id = store.insertFailed(sms())
        loseAccess()

        assertEquals(0L, store.insertFailed(sms()))
        assertFalse(store.setBox(ref(id), sms(), MessageBox.SENT))
        assertTrue(store.find(sms()) === StoreAnswer.NoAccess)
        assertTrue(store.delete(ref(id), sms()) === StoreAnswer.NoAccess)
        assertTrue(store.outboxRows() === StoreAnswer.NoAccess)
        assertTrue(store.drafts() === StoreAnswer.NoAccess)
        assertTrue(store.deleteDraft(ref(id), sms()) === StoreAnswer.NoAccess)
        assertEquals(MessageBox.FAILED, boxOf(id))
    }
}
