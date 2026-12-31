package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.codes
import com.itoolverse.sabsorted.messaging.fake.dismissed
import com.itoolverse.sabsorted.messaging.fake.made
import com.itoolverse.sabsorted.messaging.fake.madeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the person does with an alert, which the app learns late or never. */
class PosterSwipeTest {
    private val rig = AlertRig(25)

    private fun sounds(alert: NewAlert) = rig.android.sounds.count { it == alert.key.tag }

    @Test
    fun aSwipedAlertMakesNoSecondSoundAsAMissedOne() {
        val alert = alert(1)
        rig.post(alert)
        rig.android.dismiss(alert.key.tag)

        rig.poster.dismissed(alert.key.tag)
        rig.missed(alert)

        assertEquals(1, sounds(alert))
        assertFalse(rig.isShown(alert))
    }

    @Test
    fun aSwipeWhoseWordComesLateIsNotPostedAgain() {
        val alert = alert(1)
        rig.queue(listOf(alert))
        rig.android.dismiss(alert.key.tag)
        val swiped = rig.clock.now()
        var isTold = false
        rig.clock.onPause = {
            if (!isTold && rig.clock.now() - swiped >= 400) {
                isTold = true
                rig.poster.dismissed(alert.key.tag)
            }
        }

        rig.executor.runAll()

        assertEquals(1, sounds(alert))
        assertFalse(rig.isShown(alert))
        assertTrue(rig.isSeen(alert))
    }

    @Test
    fun aMissedAlertForOneThatJustGaveWayMakesNoSecondSound() {
        val alerts = rig.ordinary(1L..25)
        val first = alerts.first()
        rig.queue(alerts)
        var isPosted = false
        rig.android.onCancel = {
            if (it == first.key.tag && !isPosted) {
                isPosted = true
                rig.android.dismiss(it)
                rig.poster.postMissed(first, rig.done(first.key))
            }
        }

        rig.executor.runAll()

        assertTrue(isPosted)
        assertEquals(1, sounds(first))
    }

    // A picture message's notice, swiped away, then a code in the message under the same tag.
    @Test
    fun aCodeFoundAfterTheSilentAlertWasSwipedIsPostedAndSounds() {
        val notice = made(madeKey(1), way = AlertWay.SILENT)
        rig.post(notice)
        rig.android.dismiss(notice.key.tag)
        rig.poster.dismissed(notice.key.tag)
        rig.executor.runAll()
        val code = made(madeKey(1), codes = codes("482913"))

        rig.post(code)

        assertEquals(1, sounds(code))
        assertTrue(rig.isShown(code))
        assertEquals(AlertEnd.SHOWING, rig.ends.getValue(code.key.tag).last())
    }

    // Nothing here ever handed that tag over, so only the alert itself says that it was no code.
    @Test
    fun aCodeFoundAfterAnEarlierProcessSilentAlertWasSwipedRingsNow() {
        val notice = made(madeKey(1), way = AlertWay.SILENT)
        rig.post(notice)
        rig.restart()
        rig.android.dismiss(notice.key.tag)
        rig.poster.dismissed(notice.key.tag)
        rig.executor.runAll()
        val code = made(madeKey(1), codes = codes("482913"))

        rig.post(code)

        assertEquals(1, sounds(code))
        assertTrue(rig.isShown(code))
    }

    @Test
    fun aCodeSwipedAfterItRangNeverRingsAgain() {
        val code = made(madeKey(1), codes = codes("482913"))
        rig.post(code)
        rig.android.dismiss(code.key.tag)
        rig.poster.dismissed(code.key.tag)
        rig.executor.runAll()

        rig.post(code)
        rig.missed(code)

        assertEquals(1, sounds(code))
        assertFalse(rig.isShown(code))
    }

    // Answered as showing, it would be taken for heard.
    @Test
    fun whatIsNotPostedOverASwipedAlertIsNotAnsweredAsShowing() {
        val notice = made(madeKey(1), way = AlertWay.SILENT)
        rig.post(notice)
        rig.android.dismiss(notice.key.tag)
        rig.poster.dismissed(notice.key.tag)
        rig.executor.runAll()

        rig.post(made(madeKey(1)))

        assertEquals(AlertEnd.HELD_BACK, rig.ends.getValue(notice.key.tag).last())
        assertFalse(rig.isShown(notice))
    }

    @Test
    fun swipingTheSummaryMarksNothingItHadNotShown() {
        val first = alert(1)
        rig.poster.count(listOf(first.key to 1L), rig.done(first.key))
        rig.executor.runAll()
        val later = alert(2)
        rig.android.dismiss(SUMMARY_TAG)
        rig.marks.onSet = { tag, seen ->
            if (seen && tag == later.key.tag) assertEquals("noted unshown", 1, rig.android.summaryCount)
        }

        rig.poster.count(listOf(later.key to 2L), rig.done(later.key))
        rig.poster.dismissed(SUMMARY_TAG)
        rig.executor.runAll()

        assertEquals(1, rig.android.summaryCount)
        assertTrue(rig.isSeen(later))
        assertEquals(listOf(AlertEnd.COUNTED), rig.ends[later.key.tag])
    }

    @Test
    fun aSwipedSummaryDoesNotStayOnTheScreen() {
        val first = alert(1)
        rig.poster.count(listOf(first.key to 1L), rig.done(first.key))
        rig.executor.runAll()
        rig.android.dismiss(SUMMARY_TAG)

        // It is posted once more for another message, before the word of the swipe arrives.
        val later = alert(2)
        rig.poster.count(listOf(later.key to 2L), rig.done(later.key))
        rig.executor.runAll()
        rig.poster.dismissed(SUMMARY_TAG)
        rig.executor.runAll()

        val counted =
            rig.file
                .read()
                .counted.size
        assertEquals(counted, rig.android.summaryCount ?: 0)
    }

    @Test
    fun aProcessStartedByTheSwipeMarksOnlyWhatWasShown() {
        rig.android.delay = { 60_000 }
        val alert = alert(1)
        rig.life.dieAt = rig.life.effects + 2
        runCatching {
            rig.poster.count(listOf(alert.key to 1L), rig.done(alert.key))
            rig.executor.runAll()
        }
        runCatching { rig.restart() }
        rig.restart()
        rig.android.dismiss(SUMMARY_TAG)
        rig.android.delay = { 0 }
        rig.marks.onSet = { _, seen -> if (seen) assertEquals(1, rig.android.summaryCount) }

        rig.poster.dismissed(SUMMARY_TAG)
        rig.executor.runAll()

        assertEquals(rig.android.summaryCount == 1, rig.isSeen(alert))
    }

    @Test
    fun anUpdateDoesNotBringBackAnAlertThePersonTapped() {
        val alert = alert(1)
        rig.post(alert)
        rig.android.dismiss(alert.key.tag)

        rig.poster.update(alert)
        rig.executor.runAll()

        assertFalse(rig.android.holds(alert.key.tag))
        assertEquals(1, sounds(alert))
    }
}
