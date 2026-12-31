package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.alert.AlertEnd.COUNTED
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.messaging.fake.dismissed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10
private const val LATE_MS = 700L
private const val VERY_LATE_MS = 5_000L

/** A call that crosses another, or a look that comes between, and what else a review found. */
class PosterCrossingTest {
    private val rig = AlertRig(LIMIT)
    private val first = alert(1)

    /** [work] runs inside the next post, before Android takes it in. */
    private fun duringPost(work: () -> Unit) {
        rig.android.beforePost = {
            rig.android.beforePost = {}
            work()
        }
    }

    private fun count(vararg alerts: NewAlert) {
        alerts.forEach { rig.poster.count(listOf(it.key to it.listDateMs), rig.done(it.key)) }
        rig.executor.runAll()
    }

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    private fun assertGoneAndOthersNoted() {
        rig.post(alert(2))

        assertFalse(rig.isShown(first))
        assertEquals(1, rig.ends.getValue(first.key.tag).size)
        assertTrue(rig.isSeen(alert(2)))
        assertEquals(1, rig.ends.getValue(alert(2).key.tag).size)
    }

    @Test
    fun removedWhileItWasPosted() {
        duringPost { rig.poster.remove(first.key) }

        rig.post(first)

        assertGoneAndOthersNoted()
    }

    @Test
    fun tappedWhileItWasPosted() {
        duringPost { rig.poster.dismissed(first.key.tag) }

        rig.post(first)

        assertGoneAndOthersNoted()
        assertTrue(rig.isSeen(first))
    }

    @Test
    fun aCountInTheFirstStepOfAProcessCounts() {
        count(first)

        assertEquals(COUNTED, rig.end(first))
        assertEquals(1, rig.android.summaryCount)
    }

    @Test
    fun countedAgainItIsToldAgain() {
        count(first)
        count(first)

        assertEquals(listOf(COUNTED, COUNTED), rig.ends[first.key.tag])
    }

    @Test
    fun aDismissedHeaderDoesNotTakeTheNextOneAndItsChildrenAway() {
        val header = HEADER_PREFIX + "groupmade-up"
        rig.poster.dismissed(header)
        val alerts = (1L..2).map { alert(it, chat = "made-up") }

        rig.post(*alerts.toTypedArray())

        assertTrue(header in rig.android.tags)
        assertTrue(alerts.all(rig::isShown))
    }

    @Test
    fun anUpdateCrossingARemoveDoesNotBringItBack() {
        rig.post(first)
        duringPost { rig.poster.remove(first.key) }

        rig.poster.update(first)
        rig.executor.runAll()

        assertFalse(rig.isShown(first))
    }

    @Test
    fun aRemoveJustBeforeAnUpdateIsPostedStands() {
        rig.post(first)
        rig.android.onAllowed = {
            rig.android.onAllowed = {}
            rig.poster.remove(first.key)
        }

        rig.poster.update(first)
        rig.executor.runAll()

        assertFalse(rig.isShown(first))
    }

    @Test
    fun aCodeFoundLateCrossingATapDoesNotBringItBack() {
        rig.post(first)
        duringPost { rig.poster.dismissed(first.key.tag) }

        rig.post(code(1))

        assertFalse(rig.isShown(first))
    }

    @Test
    fun anUpdateDoesNotPutASilentAlertsShedCodeOnTheScreenUnheard() {
        rig.post(alert(1, way = AlertWay.SILENT))
        rig.android.shedUpdates = 1
        rig.queue(listOf(code(1)))

        rig.poster.update(code(1))
        rig.executor.runAll()

        assertTrue(
            rig.android
                .list()
                .single()
                .isCode,
        )
        assertEquals(1, sounds(first.key.tag))
    }

    @Test
    fun anErrorInTheNoteTakenBackLosesNoAnswer() {
        val alerts = (1L..rig.room.toLong()).map { alert(it) }
        rig.marks.onSet = { _, seen -> if (!seen) throw AssertionError("made-up error") }
        rig.queue(alerts)

        runCatching { rig.executor.runAll() }
        runCatching { rig.executor.runAll() }

        assertEquals(alerts.map { 1 }, alerts.map { rig.ends[it.key.tag]?.size ?: 0 })
    }

    @Test
    fun withASummaryThatNeverShowsNothingIsTakenDown() {
        rig.android.drops = { it == SUMMARY_TAG }
        val alerts = (1L..rig.room.toLong()).map { alert(it) }

        rig.post(*alerts.toTypedArray())

        assertTrue(alerts.all(rig::isShown))
        assertTrue(alerts.all(rig::isSeen))
        assertEquals(alerts.map { 1 }, alerts.map { rig.ends[it.key.tag]?.size ?: 0 })
    }

    @Test
    fun whatIsListedIsNotedBeforeTheSummaryIsSaved() {
        val alerts = (1L..rig.room - 1L).map { alert(it) }
        rig.post(*alerts.toTypedArray())
        val next = alert(50, received = 50)
        var wasNoted: Boolean? = null
        rig.file.onWrite = { if (wasNoted == null) wasNoted = rig.isSeen(next) }

        rig.post(next)

        assertEquals(true, wasNoted)
    }

    @Test
    fun oneThatIsMissedHoldsUpNoNoteOfAnother() {
        rig.android.delay = { if (it == first.key.tag) VERY_LATE_MS else 0 }
        var notedAt = 0L
        rig.marks.onSet = { tag, _ -> if (tag == alert(2).key.tag) notedAt = rig.clock.now() }
        val start = rig.clock.now()
        rig.queue(listOf(first, alert(2)))

        rig.executor.runAll()

        assertTrue("noted after ${notedAt - start} ms", notedAt - start < LATE_MS)
    }

    @Test
    fun aSummaryListedLateSoundsOnceForWhatItTells() {
        count(first)
        rig.android.changeDelay = { if (it == SUMMARY_TAG) LATE_MS else 0 }

        count(alert(2))

        assertEquals(2, sounds(SUMMARY_TAG))
        assertEquals(COUNTED, rig.end(alert(2)))
    }
}
