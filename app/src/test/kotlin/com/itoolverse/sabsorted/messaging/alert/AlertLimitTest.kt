package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.COUNTED
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.NOT_SHOWING
import com.itoolverse.sabsorted.messaging.alert.AlertEnd.SHOWING
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 5

/** With a limit of five: four places and the summary's. */
class AlertLimitTest {
    private val rig = AlertRig(LIMIT)

    private fun showing() = rig.android.tags - SUMMARY_TAG

    private fun tags(vararg alerts: NewAlert) = alerts.map { it.key.tag }.toSet()

    @Test
    fun theLimitByVersion() {
        assertEquals(listOf(50, 50, 25, 25, 50, 50), listOf(26, 28, 29, 30, 31, 37).map(::alertLimit))
    }

    @Test
    fun theOldestOrdinaryAlertGivesWayToTheSummaryAndAllStaySeen() {
        val alerts = (1L..7).map { alert(it) }

        rig.post(*alerts.toTypedArray())

        assertEquals(tags(*alerts.takeLast(4).toTypedArray()), showing())
        assertEquals(3, rig.android.summaryCount)
        assertTrue(alerts.all(rig::isSeen))
        assertTrue(alerts.all { rig.end(it) == SHOWING })
    }

    @Test
    fun aMessageIsNotSeenBetweenItsRemovalAndTheListedSummary() {
        val alerts = (1L..5).map { alert(it) }
        rig.post(*alerts.take(4).toTypedArray())
        val first = alerts.first()
        rig.android.delay = { if (it == SUMMARY_TAG) 300 else 0 }
        var wasRemovedSeen: Boolean? = null
        rig.android.onCancel = { if (it == first.key.tag) wasRemovedSeen = rig.isSeen(first) }
        rig.clock.onPause = { if (rig.android.summaryCount == null) assertFalse(rig.isSeen(first)) }

        rig.post(alerts.last())

        assertEquals(false, wasRemovedSeen)
        assertEquals(1, rig.android.summaryCount)
        assertTrue(rig.isSeen(first))
    }

    @Test
    fun anAlertThatCannotBeNotedAsUnseenStays() {
        val alerts = (1L..5).map { alert(it) }
        rig.post(*alerts.take(4).toTypedArray())
        rig.marks.fails = { it == alerts.first().key.tag }

        rig.post(alerts.last())

        assertTrue(rig.isShown(alerts.first()))
        assertFalse(rig.isShown(alerts[1]))
        assertTrue(rig.isShown(alerts.last()))
    }

    @Test
    fun ordinaryAlertsGiveWayToACodeBeforeAnyCode() {
        val older = code(1)
        val others = (2L..4).map { alert(it) }
        val newer = code(5)

        rig.post(older, *others.toTypedArray(), newer)

        assertTrue(rig.isShown(older))
        assertTrue(rig.isShown(newer))
        assertFalse(rig.isShown(others.first()))
    }

    @Test
    fun theCodesShowingAreTheNewest() {
        val codes = (1L..6).map { code(it) }

        rig.post(*codes.toTypedArray())

        assertEquals(tags(*codes.takeLast(4).toTypedArray()), showing())
        assertEquals(2, rig.android.summaryCount)
    }

    @Test
    fun anOlderMissedCodePushesOutNoNewerOne() {
        val codes = (10L..13).map { code(it) }
        rig.post(*codes.toTypedArray())
        val old = code(1)

        rig.missed(old)

        assertEquals(tags(*codes.toTypedArray()), showing())
        assertEquals(1, rig.android.summaryCount)
        assertEquals(COUNTED, rig.end(old))
        assertTrue(rig.isSeen(old))
        assertTrue(codes.all(rig::isSeen))
    }

    @Test
    fun aCodeJustReceivedIsTheNewestWhenTheClockWentBackADay() {
        val day = 86_400_000L
        val codes = (1L..4).map { code(it, date = day + it) }
        rig.post(*codes.toTypedArray())
        val late = code(5, date = 5, received = 900)

        rig.post(late)

        assertTrue(rig.isShown(late))
        assertFalse(rig.isShown(codes.first()))
    }

    @Test
    fun ofTwoCodesAMillisecondApartTheLaterReceivedStays() {
        val others = (1L..3).map { code(it, date = 100, received = 100 + it) }
        rig.post(*others.toTypedArray())
        val first = code(4, date = 100, received = 500)
        val second = code(5, date = 100, received = 501)

        rig.poster.post(second, rig.done(second.key))
        rig.poster.post(first, rig.done(first.key))
        val more = (6L..8).map { code(it, date = 100, received = 600 + it) }
        rig.post(*more.toTypedArray())

        assertEquals(tags(second, *more.toTypedArray()), showing())
    }

    @Test
    fun aLastCopyNeverGivesWay() {
        val copies = (1..4).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        rig.post(*copies.toTypedArray())
        val code = code(9, received = 2_000)

        rig.post(code)

        assertEquals(tags(*copies.toTypedArray()), showing())
        assertEquals(COUNTED, rig.end(code))
    }

    @Test
    fun aCodeTakenAwayBeforeItIsConfirmedStaysUnseenUntilTheSummaryListsIt() {
        rig.android.delay = { if (it == SUMMARY_TAG) 300 else 0 }
        val codes = (1L..5).map { code(it) }
        rig.clock.onPause = { if (rig.android.summaryCount == null) assertFalse(rig.isSeen(codes.first())) }

        codes.forEach { rig.poster.post(it, rig.done(it.key)) }
        rig.executor.runAll()

        assertEquals(tags(*codes.drop(1).toTypedArray()), showing())
        assertEquals(COUNTED, rig.end(codes.first()))
        assertTrue(rig.isSeen(codes.first()))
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
    fun androidsOwnHeaderIsNeverCounted() {
        for (tag in listOf(null, "ranker_group")) {
            val rig = AlertRig(LIMIT)
            rig.android.addAndroidHeader(tag)
            val alerts = (1L..5).map { alert(it) }

            rig.post(*alerts.toTypedArray())

            // It takes a place, so one alert more is in the summary.
            assertEquals(2, rig.android.summaryCount)
            assertEquals(LIMIT, rig.android.size)
        }
    }

    @Test
    fun ourGroupHeadersTakePlaces() {
        val alerts = (1L..8).map { alert(it, chat = "made-up $it") }

        rig.post(*alerts.toTypedArray())

        assertTrue(rig.android.size <= LIMIT)
        assertTrue(rig.isShown(alerts.last()))
        assertEquals(8 - alerts.count(rig::isShown), rig.android.summaryCount)
        assertTrue(alerts.all(rig::isSeen))
    }

    @Test
    fun nothingGivesWayForAHeader() {
        val others = (1L..3).map { alert(it) }
        val chat = alert(4, chat = "-4")

        rig.post(*others.toTypedArray(), chat)

        assertEquals(tags(*others.toTypedArray(), chat), showing())
        assertTrue(rig.android.cancels.isEmpty())
    }

    // Below the table's number nothing says why it did not show, so nothing is taken down for it.
    @Test
    fun onAPhoneThatKeepsFewerNothingIsTakenDownAndTheCodeIsCounted() {
        rig.android.limit = 3
        val others = (1L..3).map { alert(it) }
        rig.post(*others.toTypedArray())
        val code = code(9)

        rig.post(code)

        assertTrue(rig.android.cancels.isEmpty())
        assertFalse(rig.isShown(code))
        assertFalse(rig.isSeen(code))
    }

    @Test
    fun withTheSummaryOffWhatSoundedStaysSeenAndWhatNeverDidStaysUnseen() {
        rig.android.off.add("summary")
        val alerts = (1L..6).map { alert(it) }

        rig.post(*alerts.toTypedArray())

        // No place is kept for a summary that cannot show.
        assertEquals(tags(*alerts.takeLast(5).toTypedArray()), showing())
        assertTrue(alerts.all(rig::isSeen))

        val older = alert(0)
        rig.missed(older)
        assertEquals(NOT_SHOWING, rig.end(older))
        assertFalse(rig.isSeen(older))
    }

    @Test
    fun aSummaryThePersonClearedStartsAgain() {
        rig.post(*(1L..6).map { alert(it) }.toTypedArray())
        assertEquals(2, rig.android.summaryCount)
        rig.android.dismiss(SUMMARY_TAG)

        rig.post(alert(7))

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
        assertFalse(seenEarly)
        assertTrue(missed.all(rig::isSeen))
    }
}
