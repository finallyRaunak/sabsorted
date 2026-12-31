package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MINUTE = 60_000L

/** The second announcement of a message, which saves it when the delivery died. */
class SecondChanceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val harness by lazy { ReceivingHarness(folder.root) }

    private fun ReceivingHarness.rows() =
        (1L..10L).count { runCatching { store.android.number(MessageKind.SMS, it, "_id") }.isSuccess }

    private fun ReceivingHarness.files() = held.list().size

    @Test
    fun aMessageNeverDeliveredIsSavedAndAlerted() {
        harness.announce(sms("hello"))

        assertEquals(1, harness.rows())
        assertEquals(
            "SMS:1:$NOW",
            harness.alerts.posted
                .single()
                .key.tag,
        )
        assertEquals(listOf(harness.store.smsRef(1)), harness.followed)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun whatThisProcessSavedIsLeftAlone() {
        harness.deliver(sms("hello"))
        harness.events.clear()

        harness.announce(sms("hello"))

        assertEquals(emptyList<String>(), harness.events)
        assertEquals(1, harness.rows())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun whatThisProcessHeldIsLeftAlone() {
        harness.store.refuses = true
        harness.deliver(sms("hello"))
        harness.store.refuses = false
        harness.events.clear()

        harness.announce(sms("hello"))

        assertEquals(emptyList<String>(), harness.events)
        assertEquals(0, harness.rows())
    }

    @Test
    fun twoEqualDeliveriesAreTwo() {
        harness.deliver(sms("hello"))
        harness.deliver(sms("hello"))
        harness.store.remove(harness.store.smsRef(1))
        harness.store.remove(harness.store.smsRef(2))

        harness.announce(sms("hello"))
        harness.announce(sms("hello"))
        assertEquals(0, harness.rows())

        harness.announce(sms("hello"))
        assertEquals(1, harness.rows())
    }

    @Test
    fun whatAnEarlierProcessSavedIsFoundInTheStore() {
        harness.deliver(sms("hello"))
        harness.restart()
        harness.followed.clear()
        harness.clock = NOW + 10 * MINUTE

        harness.announce(sms("hello"))

        assertEquals(1, harness.rows())
        assertEquals(1, harness.alerts.posted.size)
        // The check for missed alerts and the sorting still have to run in this new process.
        assertEquals(listOf(harness.store.smsRef(1)), harness.followed)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aRowOlderThanTenMinutesIsNotTheSameMessage() {
        harness.deliver(sms("hello"))
        harness.restart()
        harness.clock = NOW + 10 * MINUTE + 1

        harness.announce(sms("hello"))

        assertEquals(2, harness.rows())
    }

    @Test
    fun aClockSetBackDoesNotHideAMatch() {
        harness.deliver(sms("hello"))
        harness.restart()
        harness.clock = NOW - 60 * MINUTE

        harness.announce(sms("hello"))

        assertEquals(1, harness.rows())
    }

    @Test
    fun whatAnEarlierProcessHeldIsFoundInItsFile() {
        harness.store.refuses = true
        harness.deliver(sms("hello"))
        harness.restart()
        harness.store.refuses = false

        harness.announce(sms("hello"))

        assertEquals(0, harness.rows())
        assertEquals(1, harness.files())
        assertEquals(listOf(null), harness.followed.takeLast(1))
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun andInTheReserve() {
        harness.store.refuses = true
        harness.disk.isFull = true
        harness.deliver(sms("hello"))
        harness.restart()
        harness.store.refuses = false

        harness.announce(sms("hello"))

        assertEquals(0, harness.rows())
        assertEquals(1, harness.files())
    }

    @Test
    fun anUnreadableMessageIsKnownByItsBytes() {
        harness.deliver(delivery("bad"))
        harness.restart()

        harness.announce(delivery("bad"))
        assertEquals(1, harness.files())

        harness.announce(delivery("bad, another"))
        assertEquals(2, harness.files())
        assertEquals(
            AlertContent.UNREADABLE,
            harness.alerts.posted
                .last()
                .content,
        )
    }

    @Test
    fun anUnreadableMessageThisProcessHeldIsNotLookedUp() {
        harness.deliver(delivery("bad"))
        harness.events.clear()

        harness.announce(delivery("bad"))

        assertEquals(emptyList<String>(), harness.events)
    }

    @Test
    fun anyDifferenceMakesItAnotherMessage() {
        harness.deliver(sms("hello"))
        harness.restart()

        harness.announce(sms("hello!"))
        harness.announce(sms("hello", sender = "+91 00000 99999"))
        harness.announce(IncomingSms(sms("hello").pdus, "3gpp", 2))

        assertEquals(4, harness.rows())
    }

    @Test
    fun aMessageWithNoSentTimeIsAlwaysStored() {
        harness.deliver(sms("hello~"))
        harness.restart()

        harness.announce(sms("hello~"))

        assertEquals(2, harness.rows())
    }

    @Test
    fun butNotWhenThisProcessSavedIt() {
        harness.deliver(sms("hello~"))

        harness.announce(sms("hello~"))

        assertEquals(1, harness.rows())
    }

    @Test
    fun twoDeliveriesAndOneDeathAreTwoRows() {
        harness.deliver(sms("one"))
        // The delivery of the second ended the process before it was saved.
        harness.restart()

        harness.announce(sms("one"))
        harness.announce(sms("two"))

        assertEquals(2, harness.rows())
    }

    @Test
    fun aLookUpOfTheStoreThatFailsStores() {
        harness.deliver(sms("hello"))
        harness.restart()
        harness.broken.add("findSms")

        harness.announce(sms("hello"))

        assertEquals(2, harness.rows())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aLookUpOfTheFilesThatFailsStores() {
        harness.store.refuses = true
        harness.deliver(sms("hello"))
        harness.restart()
        harness.store.refuses = false
        harness.broken.add("held")

        harness.announce(sms("hello"))

        assertEquals(1, harness.rows())
    }

    @Test
    fun withoutAccessNothingIsFoundAndTheMessageIsHeld() {
        harness.deliver(sms("hello"))
        harness.restart()
        harness.store.ready = false

        harness.announce(sms("hello"))

        assertEquals(1, harness.files())
    }

    @Test
    fun withoutTheRoleNothingIsDone() {
        harness.role = { false }

        harness.announce(sms("hello"))

        assertEquals(emptyList<String>(), harness.events)
        assertEquals(0, harness.rows())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun aRoleThatCannotBeAskedIsTakenAsHeld() {
        harness.role = { error("made-up failure") }

        harness.announce(sms("hello"))

        assertEquals(1, harness.rows())
    }

    @Test
    fun theDeliveryNeverAsksForTheRole() {
        harness.role = { error("asked") }

        harness.deliver(sms("hello"))

        assertEquals(1, harness.rows())
    }

    @Test
    fun aRowThatLacksAPartWithNothingBesideItGetsTheRawParts() {
        // The delivery ended before it could keep what it could not read.
        harness.broken.add("held")
        harness.deliver(delivery("$SENDER|hello ", "bad"))
        harness.restart()
        harness.broken.clear()
        harness.clock = NOW + MINUTE

        harness.announce(delivery("$SENDER|hello ", "bad"))

        assertEquals(1, harness.rows())
        assertTrue(harness.held.isPartMissing(harness.store.smsRef(1), NOW))
        assertEquals(0, harness.files())
    }
}
