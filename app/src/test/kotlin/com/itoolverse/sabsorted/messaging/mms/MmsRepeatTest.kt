package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.messaging.mms.pdu.MmsRead
import com.itoolverse.sabsorted.messaging.mms.pdu.readMms
import org.junit.Assert.assertEquals
import org.junit.Test

private const val TYPE = "8C82"
private const val ID = "98543100"
private const val VERSION = "8D92"
private const val FROM = "8919802B3931353535303030303030312F545950453D504C4D4E00"
private const val LOCATION = "83687474703A2F2F6D6D73632E6578616D706C652F6D2F3100"
private val NOTICE = listOf(TYPE, ID, VERSION, FROM, LOCATION)

private const val MESSAGE_TYPE = "8C84"
private const val TO = "972B3931353535303030303030332F545950453D504C4D4E00"
private val MESSAGE = listOf(MESSAGE_TYPE, ID, VERSION, FROM, TO)
private const val BODY = "84A3010102834869"

/** [headers] with [extra] after the first [at] of them. */
private fun with(
    headers: List<String>,
    extra: String,
    at: Int,
) = (headers.take(at) + extra + headers.drop(at)).joinToString("")

class MmsRepeatTest {
    private fun assertNotice(
        what: String,
        text: String,
        location: String = LAB_LOCATION,
    ) {
        val read = readMms(hex(text)) as? MmsRead.Notification
        assertEquals(
            what,
            listOf("T1", location, LAB_SENDER),
            listOf(read?.transactionId, read?.contentLocation, read?.sender),
        )
    }

    @Test
    fun aHeaderSaidTwiceLosesNothingWhereverItStands() {
        listOf(ID, FROM, LOCATION).forEach { repeated ->
            (1..NOTICE.size).forEach { assertNotice("$repeated at $it", with(NOTICE, repeated, it)) }
        }
    }

    @Test
    fun ofTwoIdsAndSendersTheFirstWins() {
        // "T2" and "+2", after the ones that count.
        listOf("98543200", "8904802B3200").forEach {
            assertNotice(it, NOTICE.joinToString("") + it)
        }
    }

    @Test
    fun aJunkLocationGivesWayToOneThatMayBeFetched() {
        // A header with nonsense in it, one with nothing, and the header's octet alone.
        listOf("83787900", "8300", "83").forEach {
            assertNotice(it, with(NOTICE, it, NOTICE.size - 1))
        }
        assertNotice("after", NOTICE.joinToString("") + "83787900")
    }

    @Test
    fun ofTwoLocationsThatMayBeFetchedTheFirstWins() {
        // "http://a"
        assertNotice("second", NOTICE.joinToString("") + "83687474703A2F2F6100")
        assertNotice("first", with(NOTICE, "83687474703A2F2F6100", 1), "http://a")
    }

    @Test
    fun aHeaderOfAMessageSaidTwiceLosesNothing() {
        listOf(ID, FROM, TO).forEach { repeated ->
            (1..MESSAGE.size).forEach {
                val read = readMms(hex(with(MESSAGE, repeated, it) + BODY)) as? MmsRead.Retrieved
                val what = "$repeated at $it"

                assertEquals(what, "T1" to LAB_SENDER, read?.transactionId to read?.sender)
                assertEquals(what, "Hi", read?.parts?.single()?.text)
            }
        }
    }

    @Test
    fun aLocationCutByAZeroIsUnreadableSoThatItsBytesAreKept() {
        val start = listOf(TYPE, ID, VERSION, FROM).joinToString("")
        // "http://mmsc." and then "example/m/1" after a zero.
        val cut = "83687474703A2F2F6D6D73632E006578616D706C652F6D2F3100"

        assertEquals(MmsRead.Unreadable, readMms(hex(start + cut)))
        assertEquals(MmsRead.Unreadable, readMms(hex(start + cut + VERSION)))
        assertEquals(MmsRead.Unreadable, readMms(hex(start + LOCATION + "20")))
    }
}
