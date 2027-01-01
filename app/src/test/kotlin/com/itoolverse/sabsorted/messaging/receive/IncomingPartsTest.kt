package com.itoolverse.sabsorted.messaging.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingPartsTest {
    private val extras =
        mapOf(
            "pdus" to arrayOf<Any?>("$SENDER|one ".toByteArray(), null, "not bytes", "$SENDER|four".toByteArray()),
            "format" to "3gpp",
            "subscription" to 3L,
        )

    @Test
    fun aPartThatIsNullOrNotBytesCountsAsOneThatCannotBeRead() {
        val joined = incomingSmsOf(extras::get).join(textReader, NOW)

        assertEquals("one four", joined.sms!!.body)
        assertTrue(joined.isPartMissing)
    }

    @Test
    fun theExtrasAreRead() {
        val raw = incomingSmsOf(extras::get)

        assertEquals(4, raw.pdus.size)
        assertEquals("3gpp", raw.format)
        assertEquals(3, raw.subId)
    }
}
