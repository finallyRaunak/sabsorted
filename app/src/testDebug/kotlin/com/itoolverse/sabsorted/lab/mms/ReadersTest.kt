// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val SENDER = "+915550000002"
private const val NOW = 1_800_000_000L
private const val SUBJECT = "9607ea436166c3a900"
private const val TO = "972b3931353535303030303030332f545950453d504c4d4e00"
private const val FROM = "8919802b3931353535303030303030322f545950453d504c4d4e00"

/** The readers against bytes built outside the app, whole, cut at every length and damaged. */
class ReadersTest {
    @Test
    fun `a notice gives what the lab keeps of it`() {
        val notice = readNotice(NOTICE)!!

        assertEquals("T1", notice.transactionId)
        assertEquals("http://10.0.2.2:8000/get/a", notice.contentLocation)
        assertEquals(SENDER, notice.from)
        assertEquals(4096L, notice.size)
        assertEquals(NOW + 259_200, notice.expiresAt(NOW))
    }

    /** [RETRIEVED] with one header's bytes, given as hex, swapped for others. */
    private fun retrievedWith(
        old: String,
        new: String,
    ): ByteArray {
        val hex = RETRIEVED.joinToString("") { "%02x".format(it) }
        assertTrue(old, old in hex)
        return bytes(hex.replaceFirst(old, new))
    }

    private fun subjectOf(header: String): String? {
        val message = readRetrieved(retrievedWith(SUBJECT, header))
        assertNotNull(header, message)
        assertEquals(header, 2, message!!.parts.size)
        return message.subject
    }

    @Test
    fun `a subject that is a bare nought or has no length is none, and the message is whole`() {
        assertNull(subjectOf("9600"))
        assertNull(subjectOf("961f00"))
    }

    @Test
    fun `a subject in a character set nobody here knows is read as UTF-8`() {
        assertEquals("Caf\u00e9", subjectOf("9607ff436166c3a900"))
    }

    @Test
    fun `a subject whose length holds no closing nought is still read`() {
        assertEquals("Caf\u00e9", subjectOf("9606ea436166c3a9"))
    }

    @Test
    fun `a subject that cannot be decoded is none, and the message is whole`() {
        // A character set said to be nine octets long, in a value of three.
        assertNull(subjectOf("96030909aa"))
    }

    @Test
    fun `a subject longer than the file is a damaged file`() {
        assertNull(readRetrieved(retrievedWith(SUBJECT, "961fff7fea436166c3a900")))
    }

    @Test
    fun `any other header the message can do without does not fail it`() {
        val from = readRetrieved(retrievedWith(FROM, "89017f"))!!
        val to = readRetrieved(retrievedWith("972b3931353535303030303030332f545950453d504c4d4e00", "9700"))!!
        val date = readRetrieved(retrievedWith("85046b2b4d80", "8500"))!!

        assertNull(from.from)
        assertEquals(listOf("+915550000004"), to.to + to.cc)
        assertEquals(0L, date.dateSeconds)
        assertEquals(2, date.parts.size)
    }

    @Test
    fun `plain text that starts above ASCII is read as text, and both parts survive`() {
        // Two Devanagari letters as UTF-8, with no quote octet and no character set.
        assertEquals("\u0928\u092e", subjectOf("96e0a4a8e0a4ae00"))

        val to = readRetrieved(retrievedWith(TO, "97c3a900"))!!
        val cc = readRetrieved(retrievedWith(TO, "82c3a900"))!!
        val id = readRetrieved(retrievedWith("98523100", "98c3a900"))!!

        assertEquals("\u00e9", to.to.first())
        assertEquals("\u00e9", cc.cc.single())
        assertEquals("\u00e9", id.transactionId)
        assertEquals(listOf(2, 2, 2), listOf(to, cc, id).map { it.parts.size })
    }

    @Test
    fun `an address with a character set and no text is none`() {
        val from = readRetrieved(retrievedWith(FROM, "89038001ea"))!!
        val to = readRetrieved(retrievedWith(TO, "9701ea"))!!
        val cc = readRetrieved(retrievedWith(TO, "8201ea"))!!

        assertNull(from.from)
        assertEquals(listOf("+915550000004"), to.to)
        assertEquals(emptyList<String>(), cc.cc)
    }

    @Test
    fun `a notice reads right after plain text that starts above ASCII`() {
        val hex = NOTICE.joinToString("") { "%02x".format(it) }
        assertTrue(hex.startsWith("8c82"))
        // Subject, Reply-Charging-ID and the three application ids, as unquoted UTF-8, and a
        // message class written as text.
        for (header in listOf("96", "9e", "b7", "b8", "b9").map { it + "e0a4a800" } + "8a6175746f00") {
            val notice = readNotice(bytes("8c82" + header + hex.drop(4)))

            assertNotNull(header, notice)
            assertEquals(header, "http://10.0.2.2:8000/get/a", notice!!.contentLocation)
            assertEquals(header, "T1", notice.transactionId)
            assertEquals(header, SENDER, notice.from)
            assertEquals(header, 4096L, notice.size)
            assertEquals(header, NOW + 259_200, notice.expiresAt(NOW))
        }
    }

    @Test
    fun `a notice does without a sender that cannot be decoded`() {
        val hex = NOTICE.joinToString("") { "%02x".format(it) }
        val at = hex.indexOf("89")
        val length = hex.substring(at + 2, at + 4).toInt(16)
        val damaged = hex.substring(0, at) + "89017f" + hex.substring(at + 4 + 2 * length)

        val notice = readNotice(bytes(damaged))!!

        assertNull(notice.from)
        assertEquals("http://10.0.2.2:8000/get/a", notice.contentLocation)
    }

    @Test
    fun `unknown headers are skipped, whatever form their value has`() {
        val extra =
            bytes("b085") + // a one octet value
                bytes("b103010203") + // a value with a short length
                bytes("b21f0201ff") + // a value with a long length
                bytes("b378797a00") + // a text value
                "X-Made-Up\u0000value\u0000".toByteArray() // a header named in text

        val notice = readNotice(NOTICE.copyOfRange(0, 2) + extra + NOTICE.copyOfRange(2, NOTICE.size))

        assertEquals("T1", notice?.transactionId)
        assertEquals(SENDER, notice?.from)
    }

    @Test
    fun `a header that cannot be skipped safely makes the notice not readable`() {
        // A shift to another header code page.
        assertNull(readNotice(NOTICE.copyOfRange(0, 2) + bytes("7f02") + NOTICE.copyOfRange(2, NOTICE.size)))
        assertNull(readNotice(NOTICE.copyOfRange(0, 2) + bytes("05") + NOTICE.copyOfRange(2, NOTICE.size)))
    }

    @Test
    fun `a notice without its address to fetch from is not readable`() {
        assertNull(readNotice(bytes("8c82985431008d92")))
        assertNull(readNotice(RETRIEVED))
    }

    @Test
    fun `a notice cut at any length never crashes, and has no shortened address`() {
        for (length in 0 until NOTICE.size) {
            assertNull("at $length", readNotice(NOTICE.copyOf(length)))
        }
    }

    @Test
    fun `a message gives its people and parts`() {
        val message = readRetrieved(RETRIEVED)!!

        assertEquals(SENDER, message.from)
        assertEquals(listOf("+915550000003", "+915550000004"), message.to)
        assertEquals(1_798_000_000L, message.dateSeconds)
        assertEquals("Caf\u00e9", message.subject)
        assertEquals("R1", message.transactionId)
        assertEquals(listOf("text/plain", "image/png"), message.parts.map { it.contentType })
        assertEquals("Hi", String(message.parts[0].stored()))
        assertEquals("text.txt", message.parts[0].location)
        assertArrayEquals(byteArrayOf(1, 2, 3), message.parts[1].stored())
    }

    @Test
    fun `a message cut at any length is never read as complete`() {
        for (length in 0 until RETRIEVED.size) {
            assertNull("at $length", readRetrieved(RETRIEVED.copyOf(length)))
        }
    }

    @Test
    fun `bytes after the last part make it not readable`() {
        assertNull(readRetrieved(RETRIEVED + 0))
    }

    @Test
    fun `huge lengths are refused before anything is made`() {
        val body = RETRIEVED.indexOf(0xB3.toByte())
        val head = RETRIEVED.copyOf(body + 1)

        assertNull(readRetrieved(head + bytes("8fffffff7f")))
        assertNull(readRetrieved(head + bytes("018fffffff7f8fffffff7f83")))
        assertNull(readNotice(NOTICE.copyOf(2) + bytes("981f") + bytes("8fffffff7f")))
    }

    @Test
    fun `damaged bytes never crash a reader`() {
        val random = Random(1)
        repeat(3000) {
            for (original in listOf(NOTICE, RETRIEVED)) {
                val damaged = original.copyOf()
                repeat(1 + random.nextInt(3)) { damaged[random.nextInt(damaged.size)] = random.nextInt().toByte() }
                readNotice(damaged)
                readRetrieved(damaged)
            }
        }
    }

    @Test
    fun `a send request is written as built outside the app`() {
        val numbers = listOf("+915550000003", "+915550000004", "+915550000005")

        assertArrayEquals(SEND_REQUEST, writeSendRequest("T1", numbers, "Hi", byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `both acknowledgements are written as built outside the app`() {
        assertArrayEquals(NOTIFY_RESPONSE, writeAcknowledgement("T1", deferred = false))
        assertArrayEquals(ACKNOWLEDGEMENT, writeAcknowledgement("R1", deferred = true))
    }

    @Test
    fun `nothing read shows its content when printed`() {
        val shown = "${readNotice(NOTICE)} ${readRetrieved(RETRIEVED)} ${readRetrieved(RETRIEVED)!!.parts}"

        listOf("915550", "10.0.2.2", "Hi", "text.txt", "Caf").forEach { assertEquals(it, false, it in shown) }
    }
}
