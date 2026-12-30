package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The second try at a message that could be kept nowhere. */
class LastCopyAgainTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val harness by lazy { ReceivingHarness(folder.root, reserveSize = 0) }
    private val text = "a".repeat(1_500)
    private val old get() =
        harness.alerts.posted
            .take(2)
            .map { it.key }

    private fun lose() {
        harness.store.refuses = true
        harness.disk.isFull = true
        harness.deliver(sms(text))
    }

    private fun recover() {
        harness.store.refuses = false
        harness.disk.isFull = false
    }

    @Test
    fun failingAgainItsLastCopyTakesThePlaceOfTheFirst() {
        lose()

        harness.announce(sms(text))

        assertEquals(
            old,
            harness.alerts.posted
                .drop(2)
                .map { it.key },
        )
        assertEquals(emptyList<AlertKey>(), harness.alerts.removed)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun savedThenTheLastCopyGoesOnceTheNewAlertShows() {
        lose()
        recover()
        harness.alerts.confirms = false

        harness.announce(sms(text))

        assertEquals(
            "SMS:1:${NOW + 1}",
            harness.alerts.posted
                .last()
                .key.tag,
        )
        assertEquals(emptyList<AlertKey>(), harness.alerts.removed)
        harness.alerts.confirmAll()
        assertEquals(old.toSet(), harness.alerts.removed.toSet())
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun heldThenTheLastCopyGoesToo() {
        lose()
        harness.disk.isFull = false

        harness.announce(sms(text))

        assertEquals(
            AlertContent.TEXT,
            harness.alerts.posted
                .last()
                .content,
        )
        assertEquals(old.toSet(), harness.alerts.removed.toSet())
    }

    @Test
    fun theLastCopyStaysWhenTheNewAlertDoesNotShow() {
        lose()
        recover()
        harness.alerts.end = AlertEnd.NOT_SHOWING

        harness.announce(sms(text))

        assertEquals(emptyList<AlertKey>(), harness.alerts.removed)
        assertFalse(harness.isAnyInHand)
    }

    @Test
    fun theLastCopyGoesWhenTheNewAlertIsHeldBackOnPurpose() {
        harness.state.state = AlertState(blocked = setOf("PHONE_NUMBER:+910000012345"))
        lose()
        recover()

        harness.announce(sms(text))

        assertEquals(old.toSet(), harness.alerts.removed.toSet())
    }
}
