package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.isFetchable
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** What follows the last header of a good notice: stray octets, and headers cut off. */
private val TAILS =
    listOf(
        "00",
        "0000",
        "FF",
        "0D0A",
        "7F",
        "1F",
        "96",
        "961F",
        "96050A",
        "850401",
        "8E02",
        "89",
        "890580",
        "83",
        "8300",
        "834100",
        "98",
        "9800",
        "984100",
        "8905800442000000",
        "88058103",
        "00582D",
        "00582D5900",
        "8D92582D",
        "8D92582D5900",
    )

/** The headers of the lab notice one at a time, so that something can stand between them. */
private val HEADERS =
    listOf(
        "8C82",
        "98543100",
        "8D92",
        "8919802B3931353535303030303030312F545950453D504C4D4E00",
        "83687474703A2F2F6D6D73632E6578616D706C652F6D2F3100",
    )

private const val MESSAGE_HEAD = "8C84985231008D92"

/** Content type mixed, one text part saying "Hi". */
private const val MESSAGE_BODY = "A3010102834869"

class MmsDamageTest {
    private fun assertLabNotice(
        what: String,
        bytes: ByteArray,
    ) {
        val read = readMms(bytes)
        assertTrue(what, read is MmsRead.Notification)
        read as MmsRead.Notification
        assertEquals(
            what,
            listOf("T1", LAB_LOCATION, LAB_SENDER),
            listOf(read.transactionId, read.contentLocation, read.sender),
        )
    }

    @Test
    fun aGoodNoticeWithSomethingAfterItIsStillRead() {
        TAILS.forEach { assertLabNotice(it, LAB_NOTICE + hex(it)) }
    }

    @Test(timeout = 4_000)
    fun aGoodNoticeWithNoiseAfterItIsStillRead() {
        val random = Random(20_261_231)
        repeat(3_000) {
            val noise = random.nextBytes(1 + random.nextInt(40))
            // Text straight after the location is the rest of a cut one, and another test's matter.
            if (noise[0] in ' '.code..'~'.code) noise[0] = 0
            assertLabNotice("$it", LAB_NOTICE + noise)
        }
    }

    @Test
    fun aStrayOctetBetweenTwoHeadersIsSteppedOver() {
        assertLabNotice("whole", hex(HEADERS.joinToString("")))
        listOf("00", "0000", "0D0A", "1F").forEach { stray ->
            (1..HEADERS.size).forEach { at ->
                val damaged = HEADERS.take(at).joinToString("") + stray + HEADERS.drop(at).joinToString("")
                assertLabNotice("$stray at $at", hex(damaged))
            }
        }
    }

    @Test
    fun aLocationCutShortIsUnreadable() {
        val whole = hex(HEADERS.joinToString(""))

        assertEquals(MmsRead.Unreadable, readMms(whole.copyOf(whole.size - 1)))
        assertEquals(MmsRead.Unreadable, readMms(whole.copyOf(whole.size - 8)))
    }

    @Test
    fun anAnswerThatTheMessageIsNotThereSurvivesDamageAfterIt() {
        TAILS.filterNot { it.startsWith("8905") }.forEach {
            val read = readMms(hex(MESSAGE_HEAD + "99E2" + it))

            assertEquals(it, 0xE2, (read as? MmsRead.NotRetrieved)?.status)
        }
    }

    @Test
    fun aMessageWithStrayOctetsBeforeItsBodyIsStillRead() {
        listOf("00", "0000", "0D0A", "1F").forEach {
            val read = readMms(hex(MESSAGE_HEAD + it + "84" + MESSAGE_BODY))

            assertEquals(it, "Hi", (read as? MmsRead.Retrieved)?.parts?.single()?.text)
        }
    }

    @Test
    fun anIdOrALocationMayBeginWithALowByte() {
        val bytes = hex("8C829805413100" + "8303687474703A2F2F6100")

        val read = readMms(bytes) as MmsRead.Notification

        assertEquals("\u0005A1", read.transactionId)
        assertEquals("\u0003http://a", read.contentLocation)
    }

    @Test
    fun aNestedPartThatStartsWithZeroKeepsItsBytes() {
        listOf("00", "0041424344", "010102834869FFFF").forEach {
            val data = hex(it)
            val headers = Bytes().length(1).raw(0xA3)
            val bytes =
                Bytes()
                    .raw(hex(MESSAGE_HEAD))
                    .raw(0x84, 0xA3)
                    .uintvar(1)
                    .part(headers, data)
                    .done()

            val part = (readMms(bytes) as MmsRead.Retrieved).parts.single()

            assertArrayEquals(it, data, part.data)
        }
    }

    @Test
    fun noPartsAndBytesLeftIsNotAWholeMessage() {
        assertEquals(MmsRead.Unreadable, readMms(hex(MESSAGE_HEAD + "84A300414243")))
        assertEquals(0, (readMms(hex(MESSAGE_HEAD + "84A300")) as MmsRead.Retrieved).parts.size)
    }

    @Test
    fun onlyAWebAddressMayBeFetched() {
        listOf("http://mmsc.example/1", "https://mmsc.example/1", "HTTP://MMSC.EXAMPLE").forEach {
            assertTrue(it, isFetchable(it))
        }
        val others =
            listOf(null, "", "http://", "file:///etc/hosts", "content://sms", "ftp://a.example", "mmsc.example")
        (others + listOf(" http://a.example", "http:a.example", "javascript:alert(1)")).forEach {
            assertFalse("$it", isFetchable(it))
        }
        assertTrue(isFetchable((readMms(LAB_NOTICE) as MmsRead.Notification).contentLocation))
    }
}
