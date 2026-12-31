package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.Burst
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val KEPT = 5

/** What keeps the summary from taking over what gives way. */
private enum class NoSummary { SWITCHED_OFF, NEVER_LISTED, SWITCHED_OFF_AFTER_A_START }

private enum class Older { ORDINARY, CODES, MIXED }

/**
 * A phone that keeps fewer alerts than its number says, and no summary to take over what gives way: the mark of an
 * alert that this process has not noted is asked of the store.
 */
class PosterBlindMarkTest {
    /** A tray that keeps [KEPT] while the poster thinks it has twenty more. */
    private val rig = AlertRig(25).also { it.android.limit = KEPT }

    private fun older(kind: Older) =
        (1L..KEPT).map {
            val isCode = kind == Older.CODES || (kind == Older.MIXED && it % 2 == 0L)
            if (isCode) code(it, received = it) else alert(it, received = it)
        }

    @Test
    fun afterAProcessStartEveryNewCodeIsListedAndHeard() {
        val cases = NoSummary.entries.flatMap { none -> Older.entries.map { none to it } }
        val faults =
            cases.flatMap { (noSummary, kind) ->
                listOf(1, 3).mapNotNull { count ->
                    fault(noSummary, kind, count)?.let { "$noSummary $kind $count: $it" }
                }
            }

        assertEquals(emptyList<String>(), faults)
    }

    private fun fault(
        noSummary: NoSummary,
        kind: Older,
        count: Int,
    ): String? {
        val rig = AlertRig(25).also { it.android.limit = KEPT }
        if (noSummary == NoSummary.SWITCHED_OFF) rig.android.off.add("summary")
        if (noSummary == NoSummary.NEVER_LISTED) rig.android.drops = { it == SUMMARY_TAG }
        older(kind).forEach { rig.post(it) }
        rig.restart()
        if (noSummary == NoSummary.SWITCHED_OFF_AFTER_A_START) rig.android.off.add("summary")
        val codes = (101L..100 + count).map { code(it, received = it) }
        val missing = mutableListOf<String>()
        for (code in codes) {
            rig.post(code)
            if (!rig.isShown(code) || code.key.tag !in rig.android.sounds) missing.add(code.key.tag)
        }
        return "$missing".takeIf { missing.isNotEmpty() }
    }

    @Test
    fun oneReadAsNotAlertedStaysAndTheNextGivesWay() {
        rig.android.off.add("summary")
        val older = rig.ordinary(1L..KEPT)
        rig.marks.fails = { it == older.first().key.tag }
        rig.post(*older.toTypedArray())
        rig.restart()

        rig.post(code(100, received = 100))

        assertEquals(listOf(older[1].key.tag), rig.android.cancels)
        assertEquals(older.take(2).map { it.key.tag }, rig.marks.reads)
    }

    // A code matters more.
    @Test
    fun oneWhoseMarkCannotBeReadGivesWay() {
        rig.android.off.add("summary")
        rig.marks.fails = { true }
        val older = rig.ordinary(1L..KEPT)
        rig.post(*older.toTypedArray())
        rig.restart()
        rig.marks.unreadable = { true }
        val code = code(100, received = 100)

        rig.post(code)

        assertEquals(listOf(older.first().key.tag), rig.android.cancels)
        assertTrue(rig.isShown(code))
    }

    @Test
    fun noneReadAsNotAlertedGivesWayAndEachIsAskedOnce() {
        rig.android.off.add("summary")
        rig.marks.fails = { true }
        rig.post(*rig.ordinary(1L..KEPT).toTypedArray())
        rig.restart()
        val code = code(100, received = 100)

        rig.post(code)

        assertEquals(emptyList<String>(), rig.android.cancels)
        assertEquals(AlertEnd.NOT_SHOWING, rig.end(code))
        assertEquals(KEPT, rig.marks.reads.size)
        assertEquals(
            KEPT,
            rig.marks.reads
                .toSet()
                .size,
        )
    }

    @Test
    fun noProblemAndNoLastCopyGivesWayOnAMarkThatCannotBeRead() {
        rig.android.off.add("summary")
        rig.marks.unreadable = { true }
        val problems = (1L..KEPT - 1).map { AlertKey.Problem(ProblemKind.UNSENT, it) }
        problems.forEach { rig.poster.problem(it, null) }
        rig.executor.runAll()
        val last = alert(50, key = AlertKey.LastCopy("made-up", 50))
        rig.post(last)

        rig.post(code(100, received = 100))

        assertEquals(emptyList<String>(), rig.android.cancels)
        assertEquals(emptyList<String>(), rig.marks.reads)
    }

    @Test
    fun noMarkIsAskedWhileTheSummaryCanTakeOver() {
        rig.post(*rig.ordinary(1L..KEPT).toTypedArray())
        rig.restart()

        rig.post(code(100, received = 100))

        assertEquals(emptyList<String>(), rig.marks.reads)
    }

    @Test
    fun noMarkIsAskedForACodeThatFindsAPlace() {
        rig.android.off.add("summary")
        rig.post(*rig.ordinary(1L..KEPT - 1).toTypedArray())
        rig.restart()

        rig.post(code(100, received = 100))

        assertEquals(emptyList<String>(), rig.marks.reads)
    }

    // No note is written while a code is urgent, so a burst leaves them all owed: an owed one may give way.
    @Test
    fun everyCodeOfABurstIsHeardAndTheNewestAreListed() {
        val faults =
            listOf(100L, 700L, 1_500L).flatMap { every ->
                listOf(false, true).mapNotNull { isUnshowable ->
                    val burst = Burst(every, isUnshowable, markMs = 10).play()
                    "$every $isUnshowable: unheard ${burst.unheard}, newest missing ${burst.newestMissing}"
                        .takeIf { burst.unheard.isNotEmpty() || burst.newestMissing.isNotEmpty() }
                }
            }

        assertEquals(emptyList<String>(), faults)
    }

    @Test
    fun aDeathBeforeTheOwedNoteIsWrittenLeavesTheOneThatGaveWayUnseen() {
        rig.android.off.add("summary")
        rig.android.onCancelled = { rig.life.dieAt = rig.life.effects }
        val codes = (1L..KEPT + 1).map { code(it, received = it) }
        rig.queue(codes)
        rig.executor.runAll()
        rig.restart()

        val gone = codes.filter { it.key.tag in rig.android.cancels }
        assertEquals(1, gone.size)
        assertEquals(false, rig.marks.holds(gone.single().key))
    }
}
