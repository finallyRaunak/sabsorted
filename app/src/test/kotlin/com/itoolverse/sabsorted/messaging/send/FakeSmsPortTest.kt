package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.messaging.fake.FakeSmsPort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FakeSmsPortTest {
    private val port = FakeSmsPort()

    private fun send(
        address: String = NUMBER,
        parts: List<String> = listOf("Made-up."),
        sent: Int = parts.size,
        delivered: Int? = null,
    ) = port.send(
        address,
        parts,
        1,
        List(sent) { ResultAddress(1, 1, it, false) },
        delivered?.let { count -> List(count) { ResultAddress(1, 1, it, true) } },
    )

    @Test
    fun whatTheRealOneRefusesIsRefused() {
        assertThrows(IllegalStateException::class.java) { send(parts = emptyList()) }
        assertThrows(IllegalStateException::class.java) { send(sent = 0) }
        assertThrows(IllegalStateException::class.java) { send(delivered = 2) }
        assertThrows(IllegalArgumentException::class.java) { send(address = "") }
        assertThrows(IllegalArgumentException::class.java) { send(parts = port.parts("", 1)) }

        assertEquals(0, port.handOvers.size)
    }
}
