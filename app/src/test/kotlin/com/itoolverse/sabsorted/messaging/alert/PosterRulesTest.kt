package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.COUNTED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_SHOWING
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterRulesTest {
    private val rig = AlertRig(5)

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    @Test
    fun aLateListingTakesNothingDownWhereThereIsRoom() {
        val others = listOf(alert(1), alert(2))
        rig.post(*others.toTypedArray())
        val slow = code(3)
        rig.android.delay = { if (it == slow.key.tag) 4_000 else 0 }

        rig.post(slow)

        assertTrue(others.all(rig::isShown))
        assertTrue(rig.android.cancels.none { tag -> others.any { it.key.tag == tag } })
    }

    @Test
    fun oneAlertAtMostGivesWayForEachPost() {
        val alerts = (1L..4).map { alert(it) }
        rig.post(*alerts.toTypedArray())
        val slow = code(9)
        rig.android.delay = { if (it == slow.key.tag) 4_000 else 0 }

        rig.post(slow)

        assertEquals(1, alerts.count { it.key.tag in rig.android.cancels })
    }

    @Test
    fun aSwipeBeforeTheConfirmationDoesNotSoundAgain() {
        val alert = alert(1)
        rig.android.delay = { if (it == alert.key.tag) 100 else 0 }
        rig.clock.onPause = { rig.android.dismiss(alert.key.tag) }

        rig.post(alert)

        assertEquals(1, sounds(alert.key.tag))
        assertTrue(sounds(SUMMARY_TAG) == 0)
    }

    @Test
    fun aDismissedAlertIsSeenAndNeverPostedAgain() {
        val alert = alert(1)
        rig.android.delay = { 2_000 }
        rig.poster.post(alert, rig.done(alert.key))
        rig.android.dismiss(alert.key.tag)

        rig.poster.dismissed(alert.key.tag)
        rig.executor.runAll()

        assertEquals(listOf(SHOWING), rig.ends[alert.key.tag])
        assertTrue(rig.isSeen(alert))
        assertEquals(1, rig.android.posts.size)
    }

    @Test
    fun aDismissedSummarySettlesAllItCounts() {
        val alerts = (1L..6).map { alert(it) }
        rig.android.delay = { if (it == SUMMARY_TAG) 60_000 else 0 }
        alerts.forEach { rig.poster.post(it, rig.done(it.key)) }
        rig.clock.onPause = {
            rig.android.dismiss(SUMMARY_TAG)
            rig.poster.dismissed(SUMMARY_TAG)
            rig.clock.onPause = {}
        }

        rig.executor.runAll()

        assertTrue(alerts.all(rig::isSeen))
        assertEquals(listOf(COUNTED), rig.ends[alerts.first().key.tag])
        assertTrue(
            rig.file
                .read()
                .counted
                .isEmpty(),
        )
    }

    @Test
    fun theSummaryThatTakesOverWhatSoundedIsSilent() {
        val alert = alert(1)
        rig.android.delay = { if (it == alert.key.tag) 4_000 else 0 }

        rig.post(alert)

        assertEquals(1, sounds(alert.key.tag))
        assertEquals(0, sounds(SUMMARY_TAG))
    }

    @Test
    fun anUpdateOfOneNotYetListedIsPostedAndConfirmed() {
        val alert = alert(1)
        rig.android.delay = { 300 }
        rig.poster.post(alert, rig.done(alert.key))
        val marked = alert.marked(AlertMark.POSSIBLE_SCAM)
        rig.android.shedUpdates = 1

        rig.poster.update(marked)
        rig.executor.runAll()

        val last = rig.android.posts.last() as Posting.Message
        assertEquals(AlertMark.POSSIBLE_SCAM, last.alert.mark)
        assertEquals(
            last.stamp,
            rig.android
                .list()
                .single()
                .stamp,
        )
        assertEquals(1, sounds(alert.key.tag))
    }

    @Test
    fun anErrorSettlesWhatIsOpenAndTheNextPostStartsAgain() {
        val alert = alert(1)
        rig.marks.onSet = { _, _ -> throw AssertionError("made-up error") }
        rig.poster.post(alert, rig.done(alert.key))

        assertThrows(AssertionError::class.java) { rig.executor.runAll() }
        assertEquals(1, rig.ends.getValue(alert.key.tag).size)

        rig.marks.onSet = { _, _ -> }
        val next = alert(2)
        rig.post(next)
        assertEquals(SHOWING, rig.end(next))
    }

    @Test
    fun aStepThatKeepsFailingWaitsLongerEachTime() {
        var pauses = 0
        rig.android.failsToList = true
        rig.clock.onPause = { pauses++ }

        rig.post(alert(1))

        assertTrue("$pauses looks", pauses <= 8)
        assertEquals(NOT_SHOWING, rig.end(alert(1)))
    }

    @Test
    fun aDroppedHeaderTakesNoPlace() {
        rig.android.drops = { it.startsWith(HEADER_PREFIX) }
        val alerts = listOf(alert(1, chat = "-1"), alert(2), alert(3), alert(4))

        rig.post(*alerts.toTypedArray())

        assertTrue(alerts.all(rig::isShown))
    }

    @Test
    fun anEntryWhoseMarkCannotBeWrittenDoesNotStayCounted() {
        val alerts = (1L..6).map { alert(it) }
        rig.marks.onSet = { tag, seen -> check(tag != alerts.first().key.tag || !seen) { "made-up failure" } }

        rig.post(*alerts.toTypedArray())

        assertEquals(
            rig.file
                .read()
                .counted.size,
            rig.android.summaryCount,
        )
        assertFalse(
            rig.file
                .read()
                .counted
                .any { it.tag == alerts.first().key.tag },
        )
    }

    @Test
    fun withTheSummaryOffOneThatSoundedAndGaveWayStaysSeen() {
        rig.android.off.add("summary")
        val alerts = (1L..6).map { alert(it) }
        rig.android.delay = { 300 }

        alerts.forEach { rig.poster.post(it, rig.done(it.key)) }
        rig.executor.runAll()

        assertTrue(alerts.filter { sounds(it.key.tag) > 0 }.all(rig::isSeen))
    }

    @Test
    fun aRefusedWorkerStillAnswers() {
        rig.executor.refuses = true
        val alert = alert(1)

        rig.poster.post(alert, rig.done(alert.key))

        assertEquals(listOf(NOT_SHOWING), rig.ends[alert.key.tag])
    }

    @Test
    fun oneLookAtTheListForEachStep() {
        var pauses = 0
        rig.clock.onPause = { pauses++ }
        rig.android.delay = { 300 }
        val alerts = (1L..4).map { alert(it) }
        alerts.forEach { rig.poster.post(it, rig.done(it.key)) }
        val before = rig.android.listCalls

        rig.executor.runAll()

        assertTrue("${rig.android.listCalls - before} for $pauses", rig.android.listCalls - before <= pauses + 1)
    }

    private fun NewAlert.marked(mark: AlertMark) =
        NewAlert(key, chatKey, sender, body, codes, channel, way, listDateMs, receivedElapsedMs, subId, content, mark)
}
