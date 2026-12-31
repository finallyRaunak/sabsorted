package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.messaging.fake.dismissed
import com.itoolverse.sabsorted.messaging.fake.rowKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10
private const val KEPT = 5
private const val READS = 80
private const val MS_2000 = 2_000L

/** What the poster cannot see: a list that fails, a word that is old, a tray fuller than it knows. */
class PosterBlindTest {
    private val rig = AlertRig(LIMIT)

    private fun summaryHeard() = rig.android.posting(SUMMARY_TAG)!!.heard

    private fun count(id: Long) {
        rig.poster.count(listOf(rowKey(id) to id), rig.done(rowKey(id)))
        rig.executor.runAll()
    }

    private fun isCounted(tag: String) =
        rig.file
            .read()
            .counted
            .any { it.tag == tag }

    /** A tray that keeps [KEPT] while the poster thinks it has twenty more. */
    private fun unknownFull() = AlertRig(25).also { it.android.limit = KEPT }

    @Test
    fun aFailedLookGivesUpNoCodeThatIsStillToBePosted() {
        val faults = mutableListOf<String>()
        for (failures in 1..2) {
            for (first in 1..READS) {
                val rig = unknownFull()
                rig.post(*rig.ordinary(1L..KEPT).toTypedArray())
                val code = code(100, received = 100)
                var reads = 0
                rig.android.onList = { check(++reads !in first until first + failures) { "made-up failure" } }
                rig.post(code)
                rig.android.onList = {}
                val end = rig.end(code)
                if (!rig.isShown(code) || end != AlertEnd.SHOWING) faults.add("$failures at $first: $end")
            }
        }

        assertEquals(emptyList<String>(), faults)
    }

    // The wait for a list begins anew once there has been one.
    @Test
    fun twoFailedLooksApartGiveUpNothing() {
        val code = code(100, received = 100)
        rig.android.delay = { 3_000 }
        var reads = 0
        rig.android.onList = {
            reads++
            if (reads == 3) rig.clock.advance(MS_2000)
            check(reads != 1 && reads != 3) { "made-up failure" }
        }

        rig.post(code)

        assertEquals(AlertEnd.SHOWING, rig.end(code))
    }

    // However long ago the summary was posted, one failed look is no reason to give it up.
    @Test
    fun aFailedLookLongAfterItsPostGivesUpNoSummary() {
        rig.android.delay = { 1_000 }
        var isFailed = false
        rig.android.onList = {
            if (!isFailed && rig.android.holds(SUMMARY_TAG)) {
                isFailed = true
                rig.clock.advance(3_000)
                error("made-up failure")
            }
        }

        count(1)

        assertEquals(AlertEnd.COUNTED, rig.ends.getValue(rowKey(1).tag).single())
    }

    /** A summary that told of the first was swiped; before its word, the second was counted and rang. */
    private fun oldSummaryWord(restart: Boolean) {
        count(1)
        val word = summaryHeard()
        rig.android.dismiss(SUMMARY_TAG)
        count(2)
        if (restart) rig.restart()

        rig.poster.dismissed(SUMMARY_TAG, word)
        rig.executor.runAll()

        assertTrue(rig.android.cancels.none { it == SUMMARY_TAG })
        assertEquals(1, rig.android.summaryCount)
        assertTrue(isCounted(rowKey(2).tag))
        assertFalse(isCounted(rowKey(1).tag))
    }

    @Test
    fun theWordOfAnOlderSummaryLeavesTheNewOneAlone() = oldSummaryWord(restart = false)

    @Test
    fun alsoAfterAProcessStart() = oldSummaryWord(restart = true)

    @Test
    fun onlyALoudSummaryHasANewStamp() {
        count(1)
        val first = summaryHeard()
        count(2)
        val second = summaryHeard()
        rig.poster.remove(rowKey(2))
        rig.executor.runAll()

        assertNotEquals(first, second)
        assertEquals(second, summaryHeard())
        assertEquals(1, rig.android.summaryCount)

        // A new process takes it from the listed one.
        count(3)
        val third = summaryHeard()
        rig.restart()
        rig.poster.remove(rowKey(3))
        rig.executor.runAll()

        assertEquals(third, summaryHeard())
        assertEquals(1, rig.android.summaryCount)
    }

    // The update looked while the alert was listed, and reached Android after the worker had taken it down.
    @Test
    fun anUpdateThatCrossesTheWorkersCancelLeavesItInOnePlaceAndNoted() {
        val first = alert(1, received = 1)
        rig.post(first)
        var update: Posting? = null
        rig.android.onCancel = { tag ->
            if (tag == first.key.tag && update == null) {
                rig.android.beforePost = { if (it.tag == tag) update = it }
                rig.poster.update(first)
                rig.android.beforePost = {}
            }
        }
        rig.android.onCancelled = { tag ->
            if (tag == first.key.tag) {
                rig.android.onCancelled = {}
                rig.android.post(update!!)
            }
        }

        rig.post(*rig.ordinary(2L..8).toTypedArray())

        assertNotEquals("listed and counted, or neither", rig.isShown(first), isCounted(first.key.tag))
        assertTrue("not noted", rig.isSeen(first))
    }

    // With no summary to count it, the worker's cancel left it unnoted: listed again, it is noted.
    @Test
    fun anUpdatedOneThatStaysListedAfterSuchACrossingIsNoted() {
        val first = alert(1, received = 1, way = AlertWay.SILENT)
        rig.android.off.add("summary")
        rig.post(first)
        var update: Posting? = null
        rig.android.onCancel = { tag ->
            if (tag == first.key.tag && update == null) {
                rig.android.beforePost = { if (it.tag == tag) update = it }
                rig.poster.update(first)
                rig.android.beforePost = {}
            }
        }
        rig.android.onCancelled = { tag ->
            if (tag == first.key.tag) {
                rig.android.onCancelled = {}
                rig.android.post(update!!)
                rig.poster.remove(rowKey(2))
            }
        }

        rig.post(*rig.ordinary(2L..8).toTypedArray())

        assertTrue(rig.isShown(first))
        assertTrue("not noted", rig.isSeen(first))
    }

    // With the summary given up, one not noted as seen is not what gives way on the word of no number.
    @Test
    fun withTheSummaryGivenUpAnUnreadOneStays() {
        rig.android.drops = { it == SUMMARY_TAG }
        val first = alert(1, received = 1)
        var isFailing = true
        rig.marks.fails = { isFailing && it == first.key.tag }
        rig.post(first, *rig.ordinary(2L..8).toTypedArray())
        isFailing = false
        rig.android.limit = rig.android.size

        rig.post(code(100, received = 100))

        assertTrue(rig.isShown(first))
    }

    @Test
    fun aRefusedPostDoesNotMakeTheWordOfTheShownAlertOld() {
        val first = alert(1)
        rig.post(first)
        val word = rig.android.posting(first.key.tag)!!.heard
        rig.android.off.add("codes")
        rig.post(code(1))

        rig.poster.dismissed(first.key.tag, word)
        rig.executor.runAll()

        assertFalse(rig.android.holds(first.key.tag))
    }

    @Test
    fun aCodeThatComesByUpdateIsUrgent() {
        val first = alert(1, received = 100)
        var isLost = false
        rig.android.drops = { tag -> tag == first.key.tag && !isLost.also { isLost = true } }
        var notesBefore = 0
        rig.marks.onSet = { _, _ -> if (!rig.android.holds(first.key.tag)) notesBefore++ }
        rig.queue(listOf(first) + rig.ordinary(2L..5))
        rig.poster.update(code(1))

        rig.executor.runAll()

        assertTrue(rig.isShown(first))
        assertEquals(0, notesBefore)
    }

    @Test
    fun noProblemGivesWayOnTheWordOfNoNumber() {
        val rig = unknownFull()
        val problems = (1L..KEPT).map { AlertKey.Problem(ProblemKind.UNSENT, it) }
        problems.forEach { rig.poster.problem(it, null) }
        rig.executor.runAll()

        rig.post(code(100, received = 100))

        assertEquals(emptyList<String>(), problems.map { it.tag }.filter { !rig.android.holds(it) })
    }

    @Test
    fun withTheSummaryOffOnlyOneMarkedAsSeenGivesWayOnTheWordOfNoNumber() {
        val rig = unknownFull()
        rig.android.off.add("summary")
        val unread = alert(1, received = 1)
        rig.marks.fails = { it == unread.key.tag }
        val seen = rig.ordinary(2L..KEPT)
        rig.post(unread, *seen.toTypedArray())
        val code = code(100, received = 100)

        rig.post(code)

        assertTrue(rig.isShown(unread))
        assertEquals(listOf(seen.first().key.tag), rig.android.cancels)
        assertTrue(rig.isShown(code))
    }

    @Test
    fun withNoneMarkedAsSeenNoneGivesWayAndTheCodeIsAnswered() {
        val rig = unknownFull()
        rig.android.off.add("summary")
        rig.marks.fails = { true }
        rig.post(*rig.ordinary(1L..KEPT).toTypedArray())
        val code = code(100, received = 100)

        rig.post(code)

        assertEquals(emptyList<String>(), rig.android.cancels)
        assertEquals(AlertEnd.NOT_SHOWING, rig.end(code))
    }

    // Codes go oldest first: with the older one not to be taken, the newer one stays too.
    @Test
    fun aNewerCodeDoesNotGoOnTheWordOfNoNumberWhileAnOlderOneHasToStay() {
        val rig = unknownFull()
        rig.android.off.add("summary")
        val codes = (1L..KEPT).map { code(it, received = it) }
        rig.marks.fails = { it == codes.first().key.tag }
        rig.post(*codes.toTypedArray())

        rig.post(code(100, received = 100))

        assertEquals(emptyList<String>(), rig.android.cancels)
    }

    @Test
    fun onceTheTrayIsClearedAllWorksAsAtTheStart() {
        rig.android.drops = { it == SUMMARY_TAG }
        rig.post(*rig.ordinary(1L..9).toTypedArray())
        rig.android.tags.forEach {
            rig.android.dismiss(it)
            rig.poster.dismissed(it)
        }
        rig.executor.runAll()
        rig.android.drops = { false }
        val later = rig.ordinary(13L..24)

        rig.post(*later.toTypedArray())

        assertTrue("the newest has no alert", rig.isShown(later.last()))
        assertEquals(emptyList<String>(), later.filter { !rig.isSeen(it) }.map { it.key.tag })
    }
}
