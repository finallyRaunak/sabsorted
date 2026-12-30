package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.NewSms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveriesTest {
    private val raw = delivery("$SENDER|hello")

    private fun key(
        deliveries: Deliveries,
        body: String,
        sender: String? = SENDER,
        sentAt: Long? = NOW,
        subId: Int? = 1,
    ) = deliveries.keyOf(raw, NewSms(sender, body, NOW, sentAt, subId))

    @Test
    fun oneAddedIsTakenOnce() {
        val deliveries = Deliveries()
        val key = key(deliveries, "hello")

        deliveries.add(key)
        deliveries.add(key)

        assertTrue(deliveries.take(key))
        assertTrue(deliveries.take(key))
        assertFalse(deliveries.take(key))
    }

    @Test
    fun theKeyIsOfSenderTextSentTimeAndSimAndNotOfTheArrival() {
        val deliveries = Deliveries()
        val key = key(deliveries, "hello")
        val others =
            listOf(
                key(deliveries, "hello!"),
                key(deliveries, "hello", sender = null),
                key(deliveries, "hello", sentAt = null),
                key(deliveries, "hello", subId = 2),
                key(deliveries, "bc", sender = "a"),
                key(deliveries, "c", sender = "ab"),
                deliveries.keyOf(raw, null),
            )

        assertEquals(others.size + 1, (others + key).toSet().size)
        assertEquals(key, deliveries.keyOf(raw, NewSms(SENDER, "hello", NOW + 5, NOW, 1)))
    }

    @Test
    fun theKeyHoldsNoTextAndIsOfThisProcessAlone() {
        val key = key(Deliveries(), "hello")

        assertFalse("hello" in key)
        assertFalse(SENDER in key)
        assertNotEquals(key, key(Deliveries(), "hello"))
    }

    @Test
    fun onlyTheLatestAreRemembered() {
        val deliveries = Deliveries(most = 3)
        val keys = (1..5).map { key(deliveries, "message $it") }

        keys.forEach(deliveries::add)

        assertEquals(listOf(false, false, true, true, true), keys.map(deliveries::take))
    }
}
