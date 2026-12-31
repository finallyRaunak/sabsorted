package com.itoolverse.sabsorted.messaging.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResultAddressTest {
    @Test
    fun anAddressComesBackAsItWas() {
        val addresses =
            listOf(
                ResultAddress(1, 1, 0, false),
                ResultAddress(Long.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE, true),
                ResultAddress(-42, 3, 7, false),
            )

        addresses.forEach { assertEquals(it, it.toUriString().toResultAddress()) }
    }

    @Test
    fun noTwoRequestsShareAnAddress() {
        val all =
            listOf(1L, 11L, -1L).flatMap { send ->
                listOf(1, 11).flatMap { attempt ->
                    listOf(0, 1, 11).flatMap { part ->
                        listOf(false, true).map { ResultAddress(send, attempt, part, it) }
                    }
                }
            }

        assertEquals(all.size, all.map { it.toUriString() }.toSet().size)
    }

    @Test
    fun anOddOrForeignAddressIsNone() {
        val good = ResultAddress(5, 1, 0, false).toUriString()
        assertEquals("sabsorted-result://sent/5/1/0", good)
        val odd =
            listOf(
                "",
                "tel:+915550000001",
                "content://sms/5",
                "other://sent/5/1/0",
                "sabsorted-result://read/5/1/0",
                "sabsorted-result://sent/5/1",
                "$good/2",
                "$good?x=1",
                "sabsorted-result://sent/05/1/0",
                "sabsorted-result://sent/+5/1/0",
                "sabsorted-result://sent/5/0/0",
                "sabsorted-result://sent/5/1/-1",
                "sabsorted-result://sent/99999999999999999999/1/0",
                "sabsorted-result://sent/5/9999999999/0",
                "sabsorted-result://sent/a/1/0",
            )

        odd.forEach { assertNull(it, it.toResultAddress()) }
        assertNull(null.toResultAddress())
    }
}
