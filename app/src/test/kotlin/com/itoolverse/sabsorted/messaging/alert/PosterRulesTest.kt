package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_SHOWING
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.dismissed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterRulesTest {
    private val rig = AlertRig(10)

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    @Test
    fun aLateListingTakesNothingDownWhereThereIsRoom() {
        val others = (10L..14).map { alert(it) }
        rig.post(*others.toTypedArray())
        val slow = alert(30)
        rig.android.delay = { if (it == slow.key.tag) 4_000 else 0 }

        rig.post(slow)

        assertTrue(others.all(rig::isShown))
        assertTrue(rig.android.cancels.none { tag -> others.any { it.key.tag == tag } })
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
    fun aListThatKeepsFailingEndsTheWork() {
        rig.android.failsToList = true

        rig.post(alert(1))

        assertEquals(NOT_SHOWING, rig.end(alert(1)))
    }

    @Test
    fun anEntryWhoseMarkCannotBeWrittenDoesNotStayCounted() {
        val alerts = (1L..12).map { alert(it) }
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
        val alerts = (1L..12).map { alert(it) }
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

    private fun NewAlert.marked(mark: AlertMark) =
        NewAlert(key, chatKey, sender, body, codes, channel, way, listDateMs, receivedElapsedMs, subId, content, mark)
}
