package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.COUNTED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.messaging.fake.dismissed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10

/** With a limit of ten: two places are kept free, and of the other eight one may be the summary's. */
class AlertLimitTest {
    private val rig = AlertRig(LIMIT)

    private fun showing() = rig.android.tags - SUMMARY_TAG

    private fun tags(alerts: List<NewAlert>) = alerts.map { it.key.tag }.toSet()

    private fun post(alerts: List<NewAlert>) = rig.post(*alerts.toTypedArray())

    /** The newest of [all] that are listed, as many as there is room for. */
    private fun assertNewestShowing(all: List<NewAlert>) {
        val count = showing().size
        assertTrue("$count showing", count in rig.room - 1..rig.room)
        assertTrue(rig.android.size <= rig.room)
        assertEquals(tags(all.takeLast(count)), showing())
    }

    @Test
    fun theLimitByVersion() {
        assertEquals(listOf(50, 50, 25, 25, 50, 50), listOf(26, 28, 29, 30, 31, 37).map(::alertLimit))
    }

    @Test
    fun theOldestOrdinaryAlertsGiveWayToTheSummaryAndAllStaySeen() {
        val alerts = (1L..12).map { alert(it) }

        post(alerts)

        assertNewestShowing(alerts)
        assertEquals(12 - showing().size, rig.android.summaryCount)
        assertTrue(alerts.all(rig::isSeen))
        assertTrue(alerts.all { rig.end(it) == SHOWING })
        // What gave way had sounded by its own alert.
        assertTrue(SUMMARY_TAG !in rig.android.sounds)
    }

    @Test
    fun timeAloneTakesNothingDown() {
        post((1L..12).map { alert(it) })
        val cancels = rig.android.cancels.size

        rig.clock.pause(3_600_000)
        rig.poster.update(alert(12))
        rig.executor.runAll()

        assertEquals(cancels, rig.android.cancels.size)
    }

    @Test
    fun aMessageIsNotSeenBetweenItsRemovalAndTheListedSummary() {
        val alerts = (1L..9).map { alert(it) }
        post(alerts.take(7))
        val first = alerts.first()
        rig.android.delay = { if (it == SUMMARY_TAG) 300 else 0 }
        var wasRemovedSeen: Boolean? = null
        rig.android.onCancel = { if (it == first.key.tag) wasRemovedSeen = rig.isSeen(first) }
        rig.clock.onPause = { if (rig.android.summaryCount == null) assertFalse(rig.isSeen(first)) }

        post(alerts.drop(7))

        assertEquals(false, wasRemovedSeen)
        assertTrue(rig.isSeen(first))
    }

    @Test
    fun anAlertThatCannotBeNotedAsUnseenStays() {
        val alerts = (1L..9).map { alert(it) }
        post(alerts.take(7))
        rig.marks.fails = { it == alerts.first().key.tag }

        post(alerts.drop(7))

        assertTrue(rig.isShown(alerts.first()))
        assertFalse(rig.isShown(alerts[1]))
        assertTrue(rig.isShown(alerts.last()))
    }

    @Test
    fun ordinaryAlertsGiveWayToACodeBeforeAnyCode() {
        val older = code(1)
        val others = (2L..7).map { alert(it) }
        val newer = listOf(code(8), code(9))

        post(listOf(older) + others + newer)

        assertTrue(rig.isShown(older))
        assertTrue(newer.all(rig::isShown))
        assertFalse(rig.isShown(others.first()))
    }

    @Test
    fun theCodesShowingAreTheNewest() {
        val codes = (1L..12).map { code(it) }

        post(codes)

        assertNewestShowing(codes)
        assertEquals(12 - showing().size, rig.android.summaryCount)
    }

    @Test
    fun anOlderMissedCodePushesOutNoNewerOne() {
        val codes = (10L..19).map { code(it) }
        post(codes)
        val before = showing()
        val old = code(1)

        rig.missed(old)

        assertEquals(before, showing())
        assertTrue(rig.end(old) == COUNTED || rig.end(old) == SHOWING)
        assertTrue(rig.isSeen(old))
    }

    @Test
    fun aCodeJustReceivedIsTheNewestWhenTheClockWentBackADay() {
        val day = 86_400_000L
        val codes = (1L..8).map { code(it, date = day + it) }
        post(codes)
        val late = code(20, date = 5, received = 900)

        rig.post(late)

        assertTrue(rig.isShown(late))
        assertFalse(rig.isShown(codes.first()))
    }

    @Test
    fun ofTwoCodesAMillisecondApartTheLaterReceivedStays() {
        val first = code(1, date = 100, received = 500)
        val second = code(2, date = 100, received = 501)
        rig.post(second, first)
        val more = (3L..8).map { code(it, date = 100, received = 600 + it) }

        post(more)

        assertTrue(rig.isShown(second))
        assertFalse(rig.isShown(first))
    }

    @Test
    fun aLastCopyNeverGivesWay() {
        val copies = (1..7).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        post(copies)
        val others = (20L..24).map { alert(it) }

        post(others)

        assertTrue(copies.all(rig::isShown))
        assertTrue(rig.android.cancels.none { it.startsWith("LAST:") })
    }

    @Test
    fun aCodeTakenAwayBeforeItIsConfirmedStaysUnseenUntilTheSummaryListsIt() {
        rig.android.delay = { if (it == SUMMARY_TAG) 300 else 0 }
        val codes = (1L..10).map { code(it) }
        rig.clock.onPause = { if (rig.android.summaryCount == null) assertFalse(rig.isSeen(codes.first())) }

        codes.forEach { rig.poster.post(it, rig.done(it.key)) }
        rig.executor.runAll()

        assertNewestShowing(codes)
        assertTrue(rig.isSeen(codes.first()))
        assertEquals(1, rig.ends.getValue(codes.first().key.tag).size)
    }

    @Test
    fun anAlertListedLateIsTakenOutOfTheCount() {
        val slow = alert(1)
        rig.android.delay = { if (it == slow.key.tag) 3_000 else 0 }
        var wasCounted = false
        rig.clock.onPause = { wasCounted = wasCounted || rig.android.summaryCount == 1 }

        rig.post(slow)

        assertTrue(wasCounted)
        assertEquals(1, rig.android.sounds.count { it == slow.key.tag })
        assertTrue(rig.isShown(slow))
        assertEquals(null, rig.android.summaryCount)
        assertTrue(rig.isSeen(slow))
        assertEquals(1, rig.ends.getValue(slow.key.tag).size)
    }

    @Test
    fun aSummaryThatIsTheFirstToTellSoundsOnce() {
        rig.android.drops = { it != SUMMARY_TAG }
        val alerts = listOf(alert(1), alert(2))

        alerts.forEach { rig.poster.post(it, rig.done(it.key)) }
        rig.executor.runAll()

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
        assertEquals(2, rig.android.summaryCount)
        assertTrue(alerts.all(rig::isSeen))
    }

    @Test
    fun androidsOwnHeaderTakesAPlaceAndIsNeverCounted() {
        for (tag in listOf(null, "ranker_group")) {
            val rig = AlertRig(LIMIT)
            rig.android.addAndroidHeader(tag)
            val alerts = (1L..10).map { alert(it) }

            rig.post(*alerts.toTypedArray())

            assertTrue(rig.android.size <= rig.room)
            assertEquals(alerts.count { !rig.isShown(it) }, rig.android.summaryCount)
        }
    }

    @Test
    fun ourGroupHeadersTakePlaces() {
        val alerts = (1L..16).map { alert(it, chat = "made-up ${(it - 1) / 2}") }

        post(alerts)

        assertTrue(rig.android.size <= rig.room)
        assertTrue(rig.isShown(alerts.last()))
        assertEquals(alerts.count { !rig.isShown(it) }, rig.android.summaryCount)
        assertTrue(alerts.all(rig::isSeen))
    }

    // Below the table's number nothing says why it did not show: posted again, and then room is made for it.
    @Test
    fun onAPhoneThatKeepsFewerTheOldestGivesWayForACode() {
        rig.android.limit = 3
        val others = (1L..3).map { alert(it) }
        post(others)
        val code = code(9)

        rig.post(code)

        assertEquals(listOf(others.first().key.tag), rig.android.cancels)
        assertTrue(rig.isShown(code))
        assertTrue(rig.isSeen(code))
        assertEquals(1, rig.android.sounds.count { it == code.key.tag })
    }

    @Test
    fun withTheSummaryOffWhatSoundedStaysSeen() {
        rig.android.off.add("summary")
        val alerts = (1L..12).map { alert(it) }

        post(alerts)

        assertNewestShowing(alerts)
        assertTrue(alerts.all(rig::isSeen))
    }

    @Test
    fun aSummaryThePersonClearedStartsAgain() {
        post((1L..12).map { alert(it) })
        rig.android.dismiss(SUMMARY_TAG)
        rig.poster.dismissed(SUMMARY_TAG)
        rig.executor.runAll()

        rig.post(alert(13))

        assertEquals(1, rig.android.summaryCount)
    }

    @Test
    fun manyMissedMessagesAreCountedAndToldOnce() {
        val showing = alert(1)
        rig.post(showing)
        val missed = (1L..7).map { alert(it) }
        val ends = mutableListOf<AlertEnd>()
        var seenEarly = false
        rig.android.delay = { 300 }
        rig.clock.onPause = { seenEarly = seenEarly || (rig.android.summaryCount == null && rig.isSeen(missed[1])) }

        rig.poster.count(missed.map { it.key to it.listDateMs }, ends::add)
        rig.executor.runAll()

        assertEquals(listOf(COUNTED), ends)
        assertEquals(6, rig.android.summaryCount)
        assertEquals(1, rig.android.sounds.count { it == SUMMARY_TAG })
        assertFalse(seenEarly)
        assertTrue(missed.all(rig::isSeen))
    }
}
