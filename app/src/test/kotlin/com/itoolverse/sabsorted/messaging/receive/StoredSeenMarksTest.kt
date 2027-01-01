package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoredSeenMarksTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val harness by lazy { ReceivingHarness(folder.root) }
    private val pictures = mutableListOf<String>()

    private fun marks() =
        StoredSeenMarks(harness.store, harness.held) { ref, dateMs, seen ->
            pictures.add("${ref.id} $dateMs $seen")
            true
        }

    @Test
    fun eachKeyGoesToItsOwnPlace() {
        val id = harness.store.android.addSms("date" to NOW, "seen" to 0)
        val heldId = harness.held.hold(HeldMessage.RawSms(emptyList(), null, null, NOW))!!

        assertTrue(marks().set(AlertKey.Row(harness.store.smsRef(id), NOW), true))
        assertTrue(marks().set(AlertKey.Held(heldId), true))
        assertTrue(marks().set(AlertKey.Row(MessageRef(MessageKind.MMS, 3), NOW), false))

        assertTrue(harness.store.isSeen(harness.store.smsRef(id)))
        assertTrue(
            harness.held
                .list()
                .single()
                .isAlerted,
        )
        assertEquals(listOf("3 $NOW false"), pictures)
    }

    @Test
    fun aLastCopyAndAProblemAreNotedNowhere() {
        assertFalse(marks().set(AlertKey.LastCopy("a", 1), true))
        assertFalse(marks().set(AlertKey.Problem(ProblemKind.UNSENT, 1), true))
    }

    @Test
    fun eachKeyIsReadFromItsOwnPlace() {
        val id = harness.store.android.addSms("date" to NOW, "seen" to 0)
        val row = AlertKey.Row(harness.store.smsRef(id), NOW)
        val mms = harness.store.android.addMms("date" to NOW / 1_000, "seen" to 1)
        val heldId = harness.held.hold(HeldMessage.RawSms(emptyList(), null, null, NOW))!!

        assertEquals(false, marks().isSeen(row))
        assertEquals(false, marks().isSeen(AlertKey.Held(heldId)))
        assertEquals(true, marks().isSeen(AlertKey.Row(MessageRef(MessageKind.MMS, mms), NOW)))
        marks().set(row, true)
        marks().set(AlertKey.Held(heldId), true)

        assertEquals(true, marks().isSeen(row))
        assertEquals(true, marks().isSeen(AlertKey.Held(heldId)))
    }

    @Test
    fun whatCannotBeReadIsNeitherSeenNorUnseen() {
        val id = harness.store.android.addSms("date" to NOW, "seen" to 1)

        // Another message has the id by now.
        assertNull(marks().isSeen(AlertKey.Row(harness.store.smsRef(id), NOW + 1)))
        assertNull(marks().isSeen(AlertKey.Held("made-up")))
        assertNull(marks().isSeen(AlertKey.LastCopy("a", 1)))
        assertNull(marks().isSeen(AlertKey.Problem(ProblemKind.UNSENT, 1)))
        harness.store.throwNext = 1
        assertNull(marks().isSeen(AlertKey.Row(harness.store.smsRef(id), NOW)))
        harness.store.ready = false
        assertNull(marks().isSeen(AlertKey.Row(harness.store.smsRef(id), NOW)))
    }

    @Test
    fun aStoreThatThrowsWritesNothing() {
        harness.store.throwNext = 1

        assertFalse(marks().set(AlertKey.Row(harness.store.smsRef(1), NOW), true))
    }
}
