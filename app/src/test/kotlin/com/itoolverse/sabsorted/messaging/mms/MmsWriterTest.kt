package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.OutgoingPart
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import com.itoolverse.sabsorted.messaging.mms.pdu.writeAcknowledgement
import com.itoolverse.sabsorted.messaging.mms.pdu.writeNotifyResponse
import com.itoolverse.sabsorted.messaging.mms.pdu.writeSendRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

private const val TEXT = "नमस्ते 😀"

private fun contains(
    all: ByteArray,
    some: ByteArray,
) = (0..all.size - some.size).any { at -> some.indices.all { all[at + it] == some[it] } }

class MmsWriterTest {
    @Test
    fun theAnswersToAFetchAreAsTheLabServerKnowsThem() {
        assertArrayEquals(LAB_NOTIFY_RESPONSE, writeNotifyResponse("T1"))
        assertArrayEquals(LAB_ACKNOWLEDGEMENT, writeAcknowledgement("R1"))
    }

    @Test
    fun aTransactionIdAboveAsciiIsQuotedAndGoesBackAsItCame() {
        val id = String(byteArrayOf(0xC1.toByte(), 0x41), Charsets.ISO_8859_1)

        assertArrayEquals(hex("8C85987FC141008D92"), writeAcknowledgement(id))
    }

    @Test
    fun aSendRequestStartsAsTheLabKnowsItAndReadsBack() {
        val long = TEXT.repeat(40)
        val image = ByteArray(20_000) { it.toByte() }
        val parts =
            listOf(
                OutgoingPart("text/plain", "text.txt", long.toByteArray()),
                OutgoingPart("image/png", "image.png", image),
            )
        val bytes = writeSendRequest("T1", listOf("+915550000003", "+915550000004"), parts, subject = TEXT)

        assertArrayEquals(LAB_SEND_REQUEST_START, bytes.copyOf(LAB_SEND_REQUEST_START.size))
        assertArrayEquals(
            "+915550000003/TYPE=PLMN".toByteArray(),
            bytes.copyOfRange(LAB_SEND_REQUEST_START.size + 1, LAB_SEND_REQUEST_START.size + 24),
        )
        // Read as a retrieved message, which differs by its type and by the From it must not have.
        val asRetrieved = bytes.copyOf().also { it[1] = 0x84.toByte() }
        val read = readMms(asRetrieved) as MmsRead.Retrieved
        assertEquals(listOf("+915550000003", "+915550000004"), read.to)
        assertEquals(TEXT, read.subject)
        assertEquals(long, read.parts[0].text)
        assertEquals("image.png", read.parts[1].contentLocation)
        assertArrayEquals(image, read.parts[1].data)
    }

    @Test
    fun onlyANumberIsSaidToBeOne() {
        val to = listOf("a@example.invalid", "+915550000003", "54321", "+91 (555) 00-00003", "SHOP")

        val bytes = writeSendRequest("T1", to, emptyList())

        val read = readMms(bytes.copyOf().also { it[1] = 0x84.toByte() }) as MmsRead.Retrieved
        // The reader takes the suffix off, so the bytes are what is looked at.
        assertEquals(5, read.to.size)
        listOf("+915550000003/TYPE=PLMN", "54321/TYPE=PLMN", "+9155500-00003/TYPE=PLMN").forEach {
            assertEquals(it, true, contains(bytes, "$it\u0000".toByteArray()))
        }
        listOf("a@example.invalid", "SHOP").forEach {
            assertEquals(it, true, contains(bytes, "$it\u0000".toByteArray()))
        }
    }

    @Test
    fun whatPeopleWriteBetweenDigitsIsTakenOut() {
        val written =
            mapOf(
                "+91 (0) 55500 00003" to "+915550000003",
                "+91\u00A055500\u00A000004" to "+915550000004",
                "(0) 55500 00006" to "05550000006",
            )

        val bytes = writeSendRequest("T1", written.keys.toList(), emptyList())

        written.values.forEach {
            val header = byteArrayOf(0x97.toByte()) + "$it/TYPE=PLMN\u0000".toByteArray()
            assertEquals(it, true, contains(bytes, header))
        }
    }

    @Test
    fun aSlashIsNotTakenOutOfANumber() {
        val bytes = writeSendRequest("T1", listOf("55500/00005"), emptyList())

        val header = byteArrayOf(0x97.toByte()) + "55500/00005\u0000".toByteArray()
        assertEquals(true, contains(bytes, header))
    }

    @Test
    fun withALayoutThePartsAreRelated() {
        val parts =
            listOf(
                OutgoingPart("application/smil", "smil.xml", "<smil/>".toByteArray()),
                OutgoingPart("text/x-unheard-of", "a", "x".toByteArray()),
            )

        val bytes = writeSendRequest("T1", listOf("+915550000003"), parts)

        assertEquals(true, contains(bytes, "application/smil".toByteArray()))
        assertEquals(true, contains(bytes, "<smil.xml>".toByteArray()))
        val read = readMms(bytes.copyOf().also { it[1] = 0x84.toByte() }) as MmsRead.Retrieved
        assertEquals(listOf("application/smil", "text/x-unheard-of"), read.parts.map { it.contentType })
    }
}
