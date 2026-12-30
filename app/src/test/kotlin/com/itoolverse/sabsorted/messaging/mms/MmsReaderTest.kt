package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SUBJECT_TEXT = "नमस्ते 😀 Café"

private fun notice(bytes: ByteArray) = readMms(bytes) as MmsRead.Notification

private fun retrieved(bytes: ByteArray) = readMms(bytes) as MmsRead.Retrieved

private fun noticeWith(extra: Bytes.() -> Unit) =
    Bytes()
        .raw(0x8C, 0x82, 0x98)
        .text("T9")
        .raw(0x83)
        .text("http://mmsc.example/m/9")
        .apply(extra)
        .done()

private fun retrievedWith(body: Bytes.() -> Unit) =
    Bytes()
        .raw(0x8C, 0x84, 0x98)
        .text("R9")
        .raw(0x8D, 0x92)
        .apply(body)
        .done()

private fun textPart(
    text: ByteArray,
    charset: Int = 106,
): Bytes {
    val type = Bytes().raw(0x83, 0x81)
    if (charset > 127) type.raw(2, charset shr 8, charset and 0xFF) else type.raw(0x80 or charset)
    val headers = Bytes().length(type.done().size).raw(type.done())
    return Bytes().part(headers, text)
}

class MmsReaderTest {
    @Test
    fun theLabNoticeReadsTheSame() {
        val read = notice(LAB_NOTICE)

        assertEquals("T1", read.transactionId)
        assertEquals(LAB_LOCATION, read.contentLocation)
        assertEquals(LAB_SENDER, read.sender)
        assertEquals(4096L, read.size)
        assertEquals(1_000L + 259_200, read.expiry?.atSeconds(1_000))
        assertNull(read.subject)
    }

    @Test
    fun theLabRetrievedMessageReadsTheSame() {
        val read = retrieved(LAB_RETRIEVED)

        assertEquals("R1", read.transactionId)
        assertEquals("+915550000002", read.sender)
        assertEquals(listOf("+915550000003", "+915550000004"), read.to)
        assertEquals(1_798_000_000L, read.dateSeconds)
        assertEquals("Café", read.subject)
        assertEquals(listOf("text/plain", "image/png"), read.parts.map { it.contentType })
        assertEquals("Hi", read.parts[0].text)
        assertEquals("text.txt", read.parts[0].contentLocation)
        assertArrayEquals(byteArrayOf(1, 2, 3), read.parts[1].data)
        assertTrue(read.showsItsLength)
    }

    @Test
    fun hindiAndEmojiInSubjectSenderAndText() {
        val name = "बैंक".toByteArray()
        val from =
            Bytes().raw(0x80).raw(
                Bytes()
                    .also { it.encoded(0, 106, name) }
                    .done()
                    .drop(1)
                    .toByteArray(),
            )
        val bytes =
            retrievedWith {
                raw(0x89).length(from.done().size).raw(from.done())
                encoded(0x96, 106, SUBJECT_TEXT.toByteArray())
                raw(0x84, 0xA3).uintvar(1).raw(textPart(SUBJECT_TEXT.toByteArray()).done())
            }

        val read = retrieved(bytes)

        assertEquals("बैंक", read.sender)
        assertEquals(SUBJECT_TEXT, read.subject)
        assertEquals(SUBJECT_TEXT, read.parts.single().text)
    }

    @Test
    fun eachCharacterSetIsDecoded() {
        val sets =
            mapOf(
                1015 to Charsets.UTF_16,
                1000 to Charsets.UTF_16BE,
                1013 to Charsets.UTF_16BE,
                1014 to Charsets.UTF_16LE,
                4 to Charsets.ISO_8859_1,
                3 to Charsets.US_ASCII,
                106 to Charsets.UTF_8,
            )
        for ((number, charset) in sets) {
            val text =
                if (number > 500 || number == 106) {
                    "Ā नम a"
                } else if (number == 4) {
                    "Café a"
                } else {
                    "Plain a"
                }
            val bytes =
                noticeWith { encoded(0x96, number, text.toByteArray(charset)) }
            val message =
                retrievedWith {
                    raw(0x84, 0xA3).uintvar(1).raw(textPart(text.toByteArray(charset), number).done())
                }

            assertEquals("$number", text, notice(bytes).subject)
            assertEquals("$number", text, retrieved(message).parts.single().text)
        }
    }

    @Test
    fun anUnknownCharacterSetLosesNothing() {
        val hindi = noticeWith { encoded(0x96, 2000, "नमस्ते".toByteArray()) }
        val latin = noticeWith { encoded(0x96, 2000, byteArrayOf(0x43, 0xE9.toByte())) }

        assertEquals("नमस्ते", notice(hindi).subject)
        assertEquals("Cé", notice(latin).subject)
    }

    @Test
    fun aSubjectThatCannotBeReadIsLeftOut() {
        // A value that says it is long and holds a character set number cut short.
        val bytes = noticeWith { raw(0x96, 2, 8, 0x55) }

        val read = notice(bytes)

        assertNull(read.subject)
        assertEquals("T9", read.transactionId)
    }

    @Test
    fun headersNobodyKnowsAreSteppedOver() {
        val bytes =
            noticeWith {
                raw(0xC5, 3, 1, 2, 3)
                raw(0xC6, 0x81)
                text("X-Custom").text("value")
                raw(0x89, 1, 0x81)
            }

        assertNull(notice(bytes).sender)
    }

    @Test
    fun aNoticeWithoutWhatAFetchNeedsIsUnreadable() {
        assertEquals(MmsRead.Unreadable, readMms(Bytes().raw(0x8C, 0x82, 0x98).text("T1").done()))
        assertEquals(MmsRead.Unreadable, readMms(Bytes().raw(0x8C, 0x82, 0x83).text(LAB_LOCATION).done()))
        assertEquals(MmsRead.Unreadable, readMms(ByteArray(0)))
    }

    @Test
    fun otherPushMessagesAreNotNotices() {
        // Delivery report, read report, send answer: the type is read first, so what follows does not matter.
        listOf(0x81, 0x86, 0x87, 0x88, 0x97).forEach {
            assertEquals("$it", MmsRead.Other, readMms(byteArrayOf(0x8C.toByte(), it.toByte(), 0x05)))
        }
        // A type nobody knows may be a damaged notice, which must not be dropped.
        listOf(0x00, 0x7F, 0xFF).forEach {
            assertEquals("$it", MmsRead.Unreadable, readMms(byteArrayOf(0x8C.toByte(), it.toByte())))
        }
    }

    @Test
    fun anAnswerThatTheMessageIsNotThereSaysSo() {
        val bytes = retrievedWith { raw(0x99, 0xE2) }

        assertEquals(0xE2, (readMms(bytes) as MmsRead.NotRetrieved).status)
    }

    @Test
    fun aBodyThatIsOnePartCannotShowThatItWasCut() {
        val bytes = retrievedWith { raw(0x84, 0x83).raw("Hello".toByteArray()) }

        val read = retrieved(bytes)

        assertEquals("Hello", read.parts.single().text)
        assertFalse(read.showsItsLength)
    }

    @Test
    fun partsWithinAPartAreAllKept() {
        val inner = Bytes().uintvar(2).raw(textPart("one".toByteArray()).done())
        inner.raw(textPart("two".toByteArray()).done())
        val headers = Bytes().length(1).raw(0xA6)
        val bytes = retrievedWith { raw(0x84, 0xA3).uintvar(1).part(headers, inner.done()) }

        assertEquals(listOf("one", "two"), retrieved(bytes).parts.map { it.text })
    }

    @Test
    fun aPartInBase64IsDecoded() {
        val headers =
            Bytes()
                .length(1)
                .raw(0x83)
                .text("Content-Transfer-Encoding")
                .text("base64")
        val bytes = retrievedWith { raw(0x84, 0xA3).uintvar(1).part(headers, "SGVsbG8=".toByteArray()) }

        assertEquals("Hello", retrieved(bytes).parts.single().text)
    }

    @Test
    fun theLaterNumbersOfTheTypeListAreKnownToo() {
        val types = mapOf(0x4F to "audio/*", 0x50 to "video/*", 0x52 to "application/mikey")
        types.forEach { (number, name) ->
            val headers = Bytes().raw(0x80 or number)
            val bytes = retrievedWith { raw(0x84, 0xA3).uintvar(1).part(headers, byteArrayOf(1)) }

            assertEquals(name, retrieved(bytes).parts.single().contentType)
        }
    }

    @Test
    fun nothingPrintsContent() {
        val notice = notice(LAB_NOTICE)
        val message = retrieved(LAB_RETRIEVED)
        val printed = "$notice $message ${message.parts}"

        assertNotNull(notice)
        listOf("T1", "R1", "mmsc", "5550", "Café", "Hi,", "text.txt").forEach {
            assertFalse(it, it in printed)
        }
    }
}
