package com.itoolverse.sabsorted.messaging.mms

import android.app.Activity
import com.itoolverse.sabsorted.messaging.mms.pdu.readSendRequest
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What is made of a file, of the whole message and of an answer. */
class PictureContentTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val files by lazy { SendFiles(folder.root) }

    private fun attached(
        name: String,
        type: String,
        bytes: ByteArray,
        label: String = name,
    ): Attachment {
        files.write(name, bytes)
        return Attachment(name, type, label)
    }

    private fun compose(
        limit: Int,
        vararg attached: Attachment,
    ) = PictureCompose(files, Shrinker(FakeCodec()))
        .compose("T1", listOf(ASHA), "made up words", attached.toList(), limit, dateSeconds = 1)

    @Test
    fun theWholeMessageIsAtOrUnderTheLimit() {
        val small = attached("a1", "image/jpeg", photo(300))
        val large = attached("a2", "image/png", photo(8_000))
        val document = attached("a3", "application/pdf", ByteArray(20_000), "bill.pdf")

        listOf(300_000, 100_000, 40_000).forEach { limit ->
            val made = compose(limit, small, large, document) as Composition.Made
            assertTrue("$limit: ${made.pdu.size}", made.pdu.size <= limit)
            val read = checkNotNull(readSendRequest(made.pdu))
            assertEquals(
                listOf("application/smil", "text/plain", "image/jpeg", "image/jpeg", "application/pdf"),
                read.parts.map { it.contentType },
            )
            assertEquals(
                20_000,
                read.parts
                    .last()
                    .data.size,
            )
        }
        val refused = compose(20_000, small, large, document) as Composition.Refused
        assertEquals(PictureRefusal.TooLarge(20_000), refused.reason)
    }

    @Test
    fun aFileThatIsGoneIsNotLeftOutSilently() {
        val gone = Attachment("a-gone", "application/pdf", "bill.pdf")
        val picture = Attachment("a-gone-too", "image/jpeg", "a.jpg")

        listOf(gone, picture).forEach {
            assertEquals(PictureRefusal.Unreadable, (compose(100_000, it) as Composition.Refused).reason)
        }
    }

    @Test
    fun namesInTheMessageAreAsciiAndApart() {
        val one = attached("a1", "image/jpeg", photo(10), "फोटो.heic")
        val two = attached("a2", "image/jpeg", photo(10), "फोटो.heic")
        val three = attached("a3", "application/pdf", byteArrayOf(1), "my bill (2).pdf")

        val read = readSendRequest((compose(100_000, one, two, three) as Composition.Made).pdu)!!

        val names = read.parts.map { it.contentLocation }
        assertEquals(listOf("smil.xml", "text_0.txt", "1-file.jpg", "2-file.jpg", "3-mybill2.pdf"), names)
    }

    @Test
    fun theTypeIsWhatTheBytesShow() {
        fun type(
            head: String,
            claimed: String?,
        ) = typeOf(head.toByteArray(Charsets.ISO_8859_1), claimed)

        assertEquals("image/jpeg", type("\u00FF\u00D8\u00FF\u00E0", "application/pdf"))
        assertEquals("image/png", type("\u0089PNG", null))
        assertEquals("image/gif", type("GIF89a", "image/jpeg"))
        assertEquals("image/heic", type("\u0000\u0000\u0000\u0018ftypheic", null))
        assertEquals("image/webp", type("RIFF0000WEBPVP8 ", null))
        assertEquals("image/webp-animated", type("RIFF0000WEBPVP8X0000\u0002", null))
        assertEquals("application/pdf", type("%PDF", "Application/PDF; x=1"))
        // Claims that Android keeps as text, or that are no type.
        listOf("text/plain", "application/smil", "nonsense", "a/b\u0000", null).forEach {
            assertEquals("application/octet-stream", type("made", it))
        }
    }

    // An m-send-conf with a response status.
    private fun answer(status: Int) = byteArrayOf(0x8C.toByte(), 0x81.toByte(), 0x92.toByte(), status.toByte())

    @Test
    fun onlyWhatSurelyNeverWentIsADefiniteFailure() {
        assertEquals(RESULT_ACCEPTED, pictureResult(Activity.RESULT_OK, answer(0x80)))
        // Configuration, no data network, SIM, data off, MMS off.
        (7..12).forEach { assertEquals(PICTURE_FAILED - it, pictureResult(it, null)) }
        // Unspecified, APN, no connection, HTTP, input and output, retry, too large, and codes not yet made.
        listOf(0, 1, 2, 3, 4, 5, 6, 13, 14).forEach { assertEquals(PICTURE_UNCLEAR - it, pictureResult(it, null)) }
    }

    @Test
    fun successOverHttpIsNotYetAMessageTaken() {
        listOf(0x82, 0x87, 0xE0, 0xE5).forEach {
            assertEquals(PICTURE_FAILED - 100, pictureResult(Activity.RESULT_OK, answer(it)))
        }
        listOf(null, ByteArray(0), answer(0x81), answer(0x86), answer(0xC0), byteArrayOf(0x92.toByte())).forEach {
            assertEquals(PICTURE_UNCLEAR - 100, pictureResult(Activity.RESULT_OK, it))
        }
    }
}
