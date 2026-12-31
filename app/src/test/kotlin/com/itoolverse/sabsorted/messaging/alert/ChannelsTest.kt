package com.itoolverse.sabsorted.messaging.alert

import org.junit.Assert.assertEquals
import org.junit.Test

// Android's numbers for them.
private const val LOW = 2
private const val DEFAULT = 3
private const val HIGH = 4

class ChannelsTest {
    // A channel cannot be changed once a phone has it: a change here needs a new id.
    @Test
    fun `eight channels with these ids and this loudness`() {
        assertEquals(
            listOf(
                "codes" to HIGH,
                "people" to HIGH,
                "money" to DEFAULT,
                "orders" to DEFAULT,
                "offers" to LOW,
                "other" to DEFAULT,
                "spam" to LOW,
                "problems" to HIGH,
            ),
            AlertChannelId.entries.map { it.id to it.importance },
        )
    }
}
