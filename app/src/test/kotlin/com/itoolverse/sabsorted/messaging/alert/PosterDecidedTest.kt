package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.COUNTED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_ALLOWED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10

/** The summary's place, a code found late, one that is counted and last copies that fill the places. */
class PosterDecidedTest {
    private val rig = AlertRig(LIMIT)

    private fun sounds(alert: NewAlert) = rig.android.sounds.count { it == alert.key.tag }

    private fun posts(alert: NewAlert) = rig.android.posts.count { it.tag == alert.key.tag }

    private fun copies(count: Int) = (1..count).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }

    @Test
    fun theSummarysPlaceIsKeptAlsoWithNoSummary() {
        rig.post(*(1L..rig.room.toLong()).map { alert(it) }.toTypedArray())

        assertEquals(rig.room - 1, (rig.android.tags - SUMMARY_TAG).size)
    }

    @Test
    fun aCodeFoundLateSoundsUntilItIsListedAsACode() {
        rig.post(alert(1))
        rig.android.shedUpdates = 2

        rig.post(code(1))

        assertTrue(
            rig.android
                .list()
                .single()
                .isCode,
        )
        assertEquals(2, sounds(alert(1)))

        rig.post(code(1))
        assertEquals(2, sounds(alert(1)))
    }

    @Test
    fun aMissedCodeOverAnAlertOfAnEarlierProcessSoundsOnceMore() {
        rig.post(alert(1))
        rig.restart()

        rig.missed(code(1))

        assertEquals(2, sounds(alert(1)))
        assertEquals(listOf(SHOWING, SHOWING), rig.ends[alert(1).key.tag])

        rig.restart()
        rig.missed(code(1))
        assertEquals(2, sounds(alert(1)))
    }

    @Test
    fun aMissedAlertForOneThatGaveWayOnlyAddsItsAnswer() {
        val alerts = (1L..rig.room.toLong()).map { alert(it) }
        rig.post(*alerts.toTypedArray())
        val first = alerts.first()
        assertFalse(rig.isShown(first))
        val before = posts(first)

        rig.missed(first)
        rig.restart()
        rig.missed(first)

        assertEquals(before, posts(first))
        assertEquals(listOf(SHOWING, COUNTED, COUNTED), rig.ends[first.key.tag])
    }

    @Test
    fun oneWhoseChannelIsSwitchedOffBeforeItIsListedIsNotPostedAgain() {
        rig.android.delay = { 2_000 }
        rig.queue(listOf(alert(1)))
        rig.android.switchOff("other")

        rig.executor.runAll()
        rig.android.off.clear()
        rig.post(alert(2))

        assertEquals(1, posts(alert(1)))
        assertEquals(listOf(NOT_ALLOWED), rig.ends[alert(1).key.tag])
        assertFalse(rig.isSeen(alert(1)))
    }

    // The poster's own repost of what was there before lands after the code, over it.
    @Test
    fun aCodeOvertakenByAnOlderRepostSoundsOnce() {
        rig.android.delay = { 600 }
        rig.android.beforePost = {
            if (posts(alert(1)) == 1) {
                rig.android.beforePost = {}
                rig.poster.post(code(1), rig.done(code(1).key))
            }
        }

        rig.post(alert(1))

        assertTrue(
            rig.android
                .list()
                .single()
                .isCode,
        )
        assertEquals(2, sounds(alert(1)))
    }

    @Test
    fun aCodeTakesAPlaceLeftFreeByLastCopies() {
        val copies = copies(LIMIT - 1)
        rig.post(*copies.toTypedArray())
        val code = code(100, received = 100)

        rig.post(code)

        assertTrue(rig.isShown(code))
        assertTrue(rig.isSeen(code))
        assertTrue(copies.all(rig::isShown))
        assertTrue(rig.android.cancels.isEmpty())
    }
}
