package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The store is asked once more just before a post, as a row can change while the check waits. */
class MissedPostingTest {
    private val world = CheckWorld()

    private fun tag(ref: MessageRef) = "${ref.kind}:${ref.id}:${world.store.android.number(ref.kind, ref.id, "date")}"

    @Test
    fun aRowThatIsGoneByThenGetsNoAlert() {
        val gone = world.sms(at = NOW - 2_000)
        val there = world.sms(at = NOW - 1_000)
        val kept = tag(there)
        world.whileSorting = { world.store.remove(gone) }

        world.missed()

        assertEquals(listOf(kept), world.alerted)
        assertFalse(world.inHand.holds(gone))
    }

    @Test
    fun aRowThatIsReadByThenGetsNoAlert() {
        val read = world.sms()
        world.whileSorting = { world.store.android.markRead(read.kind, read.id) }

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun aPictureNoticeThatWasReplacedByItsMessageGetsNoAlert() {
        val notice =
            MessageRef(
                MessageKind.MMS,
                world.store.android.addMms("date" to NOW / 1_000 - 1, "m_type" to 130, "creator" to OWN_PACKAGE),
            )
        world.whileSorting = {
            world.store.remove(notice)
            world.mms(at = NOW - 1_000)
        }

        world.missed()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun whereTheStoreGivesNoAnswerItAlertsAsBefore() {
        val message = world.sms()
        val expected = tag(message)
        world.whileSorting = { world.store.android.failsSmsQueries = true }

        world.missed()

        assertEquals(listOf(expected), world.alerted)
    }

    @Test
    fun theOtherRowOfADeliveryStandsInForOneThatIsGone() {
        val first = world.sms(at = NOW - 5_000, sentAt = NOW - 9_000)
        val second = world.sms(at = NOW - 4_000, sentAt = NOW - 9_000)
        val expected = tag(second)
        world.whileSorting = { world.store.remove(first) }

        world.missed()

        assertEquals(listOf(expected), world.alerted)
        assertFalse(world.inHand.holds(second))
    }

    @Test
    fun oneThatIsGoneIsNotCountedInTheSummary() {
        val all = (1..7).map { world.sms(body = "hello $it", at = NOW - 10_000 + it) }
        world.whileSorting = { world.store.remove(all.first()) }

        world.missed()

        assertEquals(6, world.alerts.counted.size)
    }

    @Test
    fun aCodeIsHeldForOneMoreReadAndNoLonger() {
        world.sms(body = OTP)
        val calls = mutableListOf<String>()
        world.whileSorting = { world.store.onCall = { calls += it } }
        world.alerts.onPost = { calls += "post" }

        world.missed()

        assertEquals(1, calls.takeWhile { it != "post" }.count { it == "unseen" })
    }

    @Test
    fun aCodeAmongFortyWaitsForItsOwnReadAloneWhereverItIs() =
        listOf(0, 20, 39).forEach { place ->
            val phone = CheckWorld()
            repeat(40) { n -> phone.sms(body = if (n == place) OTP else "hello $n", at = NOW - 50_000 + n) }
            val calls = mutableListOf<String>()
            phone.whileSorting = { phone.store.onCall = { calls += it } }
            phone.alerts.onPost = { calls += "post" }

            phone.missed()

            assertEquals("at $place", 1, calls.takeWhile { it != "post" }.count { it == "unseen" })
            assertEquals("at $place", 2, calls.count { it == "unseen" })
            assertEquals("at $place", 1, phone.alerts.posted.size)
            assertEquals("at $place", 39, phone.alerts.counted.size)
        }
}
