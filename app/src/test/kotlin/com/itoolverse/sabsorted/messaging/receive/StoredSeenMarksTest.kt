package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun aStoreThatThrowsWritesNothing() {
        harness.store.throwNext = 1

        assertFalse(marks().set(AlertKey.Row(harness.store.smsRef(1), NOW), true))
    }
}
