package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.OutgoingPart
import com.itoolverse.sabsorted.messaging.mms.pdu.writeSendRequest
import com.itoolverse.sabsorted.messaging.send.isAttachable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val OWN = "+15550000009"

/** Items about what leaves the phone: place data, addresses read, who is written to, and the message's shape. */
class PictureSafetyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file(bytes: ByteArray): File = folder.newFile().apply { writeBytes(bytes) }

    private fun ascii(text: String) = text.toByteArray(Charsets.ISO_8859_1)

    private fun box(
        type: String,
        vararg content: ByteArray,
    ): ByteArray {
        val size = 8 + content.sumOf { it.size }
        val head = ByteArray(4) { (size shr 8 * (3 - it)).toByte() }
        return content.fold(head + ascii(type)) { all, one -> all + one }
    }

    private val place = ascii("+12.3456+076.5432/")

    private fun video(inUserData: ByteArray) =
        box("ftyp", ascii("isom0000isom")) +
            box("mdat", ByteArray(100) { 7 }) +
            box("moov", box("udta", inUserData, box("name", ascii("made"))))

    private fun holds(
        bytes: ByteArray,
        text: ByteArray,
    ) = String(bytes, Charsets.ISO_8859_1).contains(String(text, Charsets.ISO_8859_1))

    @Test
    fun thePlaceOfAVideoIsOverwrittenInPlace() {
        listOf("\u00A9xyz", "loci").forEach { type ->
            val bytes = video(box(type, place))
            val file = file(bytes)

            val isLeft = stripPlace(file)

            val after = file.readBytes()
            assertFalse(type, isLeft)
            assertEquals(type, bytes.size, after.size)
            assertFalse(type, holds(after, place))
            assertTrue(type, holds(after, ascii("free")))
            assertTrue(type, holds(after, ascii("made")))
        }
    }

    @Test
    fun whatCannotBeTakenOutIsSaid() {
        val keys = video(box("meta", ByteArray(4), box("keys", ascii("com.apple.quicktime.location.ISO6709"))))
        val gif = ascii("GIF89a0000") + byteArrayOf(0x21, 0xFF.toByte(), 11) + ascii("XMP DataXMP")
        val webp = ascii("RIFF0000WEBPVP8X") + byteArrayOf(10, 0, 0, 0) + ByteArray(10) + ascii("EXIF") + ByteArray(4)

        assertTrue(stripPlace(file(keys)))
        assertTrue(stripPlace(file(gif)))
        assertTrue(stripPlace(file(webp)))
    }

    @Test
    fun aFileWithoutPlaceDataIsNotFlagged() {
        val clean = video(box("free", ByteArray(8)))

        assertFalse(stripPlace(file(clean)))
        assertFalse(stripPlace(file(ascii("GIF89a0000"))))
        assertFalse(stripPlace(file(ascii("%PDF made up"))))
    }

    @Test
    fun madeUpBoxSizesEndTheWalk() {
        val random = kotlin.random.Random(1)
        val whole = video(box("\u00A9xyz", place))
        repeat(300) {
            val bytes = whole.copyOf()
            repeat(4) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            val file = file(bytes)
            stripPlace(file)
            assertEquals(bytes.size.toLong(), file.length())
        }
    }

    @Test
    fun theFlagComesWithTheAttachmentAndItsPreview() =
        PictureWorld().use { phone ->
            val added = phone.attach(ascii("GIF89a0000XMP DataXMP"), "image/gif", "a.gif") as AttachEnd.Added

            assertTrue(added.hasPlace)
            assertTrue(attachmentsOf(phone.draftRow()!!.attachmentFiles).single().mayHoldPlace)
        }

    @Test
    fun whatIsOrClaimsToBeAPictureIsWrittenAnew() {
        fun isStill(
            head: String,
            claimed: String?,
        ) = Attachment("a", typeOf(ascii(head), claimed), "x").isStill

        val box = "\u0000\u0000\u0000\u0018ftyp"
        listOf("msf1", "hevc", "hevx", "avis", "heif").forEach {
            assertTrue(it, isStill("$box$it", "application/octet-stream"))
        }
        // The brand is among the compatible ones.
        assertTrue(isStill("${box}abcd\u0000\u0000\u0000\u0000mif1", null))
        assertTrue(isStill("II*\u0000", null))
        assertTrue(isStill("MM\u0000*", "application/pdf"))
        assertTrue(isStill("made up", "image/tiff"))
        assertTrue(isStill("made up", "image/x-new-kind"))
        assertTrue(isStill("made up", "image/gif"))
        assertFalse(isStill("GIF89a", "image/jpeg"))
        assertFalse(isStill("RIFF0000WEBPVP8X0000\u0002", "image/webp"))
        assertFalse(isStill("${box}isom", "video/mp4"))
    }

    @Test
    fun onlyAnotherAppsContentIsRead() {
        fun isRead(
            scheme: String,
            authority: String?,
        ) = isAttachable("$scheme://${authority.orEmpty()}/1", "com.itoolverse.sabsorted")

        assertTrue(isRead("content", "media"))
        listOf("mms", "sms", "mms-sms", "0@sms", "com.android.contacts", "contacts", "com.itoolverse.sabsorted.mms")
            .forEach { assertFalse(it, isRead("content", it)) }
        assertFalse(isRead("file", null))
        assertFalse(isRead("content", null))
    }

    @Test
    fun nothingIsAskedOfAnAddressThatMayNotBeRead() {
        fun asked(address: String) = askedOf(address, "com.itoolverse.sabsorted") { "the answer" }

        assertEquals("the answer", asked("content://media/1"))
        assertEquals(null, asked("content://sms/1"))
        assertEquals(null, asked("file:///made/up"))
        assertEquals(null, askedOf("content://media/1", "com.itoolverse.sabsorted") { error("made up failure") })
    }

    private fun plan(
        vararg to: String,
        own: Map<Int, String>? = mapOf(1 to OWN),
        countries: Map<Int, String> = emptyMap(),
    ): String {
        var made = ""
        PictureWorld().use { phone ->
            phone.own = own
            phone.world.countries = countries
            phone.draft("made up words")
            val start = phone.send(*to)
            made =
                if (phone.given.isEmpty()) {
                    "$start"
                } else {
                    phone.given
                        .single()
                        .to
                        .joinToString()
                }
        }
        return made
    }

    @Test
    fun onePersonInTwoFormsIsWrittenToOnce() {
        val made = plan("5550000001", "+915550000001", "+915550000002", countries = mapOf(1 to "IN"))

        assertEquals("+915550000001, +915550000002", made)
    }

    @Test
    fun anOwnNumberThatIsBlankOrTooShortIsNotKnown() {
        listOf("", " ", "+91", "12345").forEach {
            val made = plan("+915550000001", "+915550000002", own = mapOf(1 to it))

            assertEquals(it, "${PictureStart.Refused(PictureRefusal.OwnNumberUnknown)}", made)
        }
    }

    @Test
    fun theHeadersAreThoseAndroidsComposerWrites() {
        val parts = listOf(OutgoingPart("text/plain", "text_0.txt", ascii("hi")))

        val made = writeSendRequest("T1", listOf("+915550000001"), parts, dateSeconds = 0x01020304L)

        val expected =
            byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x98.toByte()) + ascii("T1\u0000") +
                intArrayOf(0x8D, 0x92, 0x85, 4, 1, 2, 3, 4, 0x89, 1, 0x81, 0x97).bytes() +
                ascii("+915550000001/TYPE=PLMN\u0000") +
                // Class personal, expiry in 7 days, priority normal, no delivery report, no read report.
                intArrayOf(0x8A, 0x80, 0x88, 5, 0x81, 3, 0x09, 0x3A, 0x80, 0x8F, 0x81, 0x86, 0x81, 0x90, 0x81, 0x84)
                    .bytes()
        assertEquals(expected.toList(), made.copyOf(expected.size).toList())
    }

    private fun IntArray.bytes() = ByteArray(size) { this[it].toByte() }

    @Test
    fun theFirstPartIsALayoutThatNamesTheOthers() {
        PictureWorld().use { phone ->
            phone.draft("made up words")
            phone.attach()
            phone.attach(ascii("%PDF made up"), "application/pdf", "bill.pdf")
            phone.send()

            val pdu = phone.files.read(phone.sends().single().pduFile!!)!!
            val parts =
                checkNotNull(
                    com.itoolverse.sabsorted.messaging.mms.pdu
                        .readSendRequest(pdu),
                ).parts
            assertEquals("application/smil", parts.first().contentType)
            val layout = String(parts.first().data)
            val named = Regex("src=\"([^\"]+)\"").findAll(layout).map { it.groupValues[1] }.toSet()
            assertEquals(parts.drop(1).map { it.contentLocation }.toSet(), named)
            assertTrue(layout, "<img src=\"1-holiday.jpg\"" in layout && "<text src=\"text_0.txt\"" in layout)
            assertEquals(listOf("made up words"), phone.given.single().texts)
        }
    }
}
