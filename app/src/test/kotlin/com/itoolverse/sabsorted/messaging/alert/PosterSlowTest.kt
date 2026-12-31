package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.messaging.fake.rowKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 10
private const val SLOW_MS = 30_000L

/** A summary or an alert that shows late, and what gives way meanwhile. */
class PosterSlowTest {
    private val rig = AlertRig(LIMIT)

    private fun sounds(tag: String) = rig.android.sounds.count { it == tag }

    private fun summaryShowsAfter(ms: Long) {
        rig.android.changeDelay = { if (it == SUMMARY_TAG) ms else 0 }
    }

    private fun isCounted(tag: String) =
        rig.file
            .read()
            .counted
            .any { it.tag == tag }

    private fun remove(key: AlertKey) {
        rig.poster.remove(key)
        rig.executor.runAll()
    }

    // Each step is done that long after the start, while the worker is at work all the while: an alert that Android
    // lists very late keeps it watching.
    private fun whileAtWork(vararg steps: Pair<Long, () -> Unit>) {
        val start = rig.clock.now()
        val left = ArrayDeque(steps.toList())
        rig.clock.onPause = {
            while (left.isNotEmpty() && rig.clock.now() - start >= left.first().first) left.removeFirst().second()
        }
        val late = alert(90, received = 90)
        rig.android.delay = { if (it == late.key.tag) SLOW_MS else 0 }
        rig.queue(listOf(late))
        rig.executor.runAll()
        rig.clock.onPause = {}
        assertTrue("steps not reached", left.isEmpty())
    }

    private fun queueRemove(key: AlertKey) = rig.poster.remove(key)

    private fun queueCodes() = rig.queue((20L..22L).map { code(it, received = it) })

    private fun lost(old: List<NewAlert>) = old.filter { !rig.isShown(it) && !isCounted(it.key.tag) }.map { it.key.tag }

    // It took all its tries to show. The next change to it gets as many again.
    @Test
    fun aSummarySlowToShowOnceIsWaitedForAgain() {
        val old = rig.ordinary(1L..11L)
        rig.post(*old.take(9).toTypedArray())

        whileAtWork(
            3_000L to {
                summaryShowsAfter(2_200)
                rig.queue(old.drop(9))
            },
            6_000L to {
                summaryShowsAfter(4_000)
                queueRemove(old[0].key)
            },
            6_800L to ::queueCodes,
        )

        assertEquals(emptyList<String>(), lost(old.drop(1)))
    }

    // The same when it was given up, and then showed after all.
    @Test
    fun aSummaryGivenUpAndThenSeenIsWaitedForAgain() {
        val old = rig.ordinary(1L..10L)
        rig.post(*old.toTypedArray())

        whileAtWork(
            2_000L to {
                summaryShowsAfter(3_000)
                queueRemove(old[0].key)
            },
            5_500L to { queueRemove(rig.ordinary(98L..98L).single().key) },
            6_000L to {
                summaryShowsAfter(4_000)
                queueRemove(old[1].key)
            },
            6_800L to ::queueCodes,
        )

        assertEquals(emptyList<String>(), lost(old.drop(2)))
    }

    // A problem that Android lists very late keeps the worker at work, and the summary shows meanwhile.
    private fun countedWithASummaryListedAfter(ms: Long): List<NewAlert> {
        val problem = AlertKey.Problem(ProblemKind.UNSENT, 1)
        val late = mapOf(problem.tag to SLOW_MS, SUMMARY_TAG to ms)
        rig.android.delay = { late[it] ?: 0 }
        val counted = rig.ordinary(30L..31L)
        rig.poster.problem(problem, null)
        rig.poster.count(counted.map { it.key to it.listDateMs }, rig.done(counted[0].key))
        return counted
    }

    private fun swipeSummary() {
        val heard = checkNotNull(rig.android.posting(SUMMARY_TAG)).heard
        rig.android.dismiss(SUMMARY_TAG)
        rig.poster.dismissed(SUMMARY_TAG, heard)
        rig.executor.runAll()
    }

    // Given up and then listed in the same run of the worker: what it counts is told, and a swipe ends it.
    @Test
    fun aSummaryListedVeryLateStillTellsWhatItCounts() {
        listOf(8_000L, 10_000L).forEach { ms ->
            val rig = PosterSlowTest()
            val counted = rig.countedWithASummaryListedAfter(ms)
            rig.rig.executor.runAll()

            assertEquals("$ms", listOf(true, true), counted.map(rig.rig::isSeen))

            rig.swipeSummary()
            repeat(2) { rig.remove(rowKey(99)) }

            assertFalse("$ms", SUMMARY_TAG in rig.rig.android.tags)
        }
    }

    // One counted as the late summary is first seen is not in it: it is not told by that one.
    @Test
    fun aSummaryListedLateTellsNothingOfWhatWasCountedSince() {
        val counted = countedWithASummaryListedAfter(8_000)
        val since = alert(32)
        val start = rig.clock.now()
        rig.android.onList = {
            if (rig.clock.now() - start >= 8_000) {
                rig.android.onList = {}
                rig.android.shedUpdates = Int.MAX_VALUE
                rig.poster.count(listOf(since.key to 32L), rig.done(since.key))
            }
        }

        rig.executor.runAll()

        assertEquals(listOf(true, true), counted.map(rig::isSeen))
        assertFalse(rig.isSeen(since))
        assertTrue(isCounted(since.key.tag))
    }

    // Only a listed one can give way: an older code that Android has and does not list yet stays.
    @Test
    fun aNewerCodeGivesWayWhileAnOlderOneIsNotListedYet() {
        val copies = (1..LIMIT - 3).map { alert(it.toLong(), key = AlertKey.LastCopy("made-up", it)) }
        rig.post(*copies.toTypedArray())
        val late = code(20, received = 20)
        val listed = code(21, received = 21)
        rig.android.delay = { if (it == late.key.tag) SLOW_MS else 0 }
        rig.queue(listOf(late))
        rig.post(listed)

        rig.post(code(22, received = 22), code(23, received = 23))

        assertTrue(listed.key.tag in rig.android.cancels)
        assertFalse(late.key.tag in rig.android.cancels)
        assertTrue(isCounted(listed.key.tag) && rig.isSeen(listed))
    }

    // Known and left: a group's header with no listed child is taken down, and Android takes a child it has not
    // listed with it. That one is not noted as alerted, and sounds again when it is found missed.
    @Test
    fun aChildNotYetListedGoesWithItsHeaderAndSoundsAgain() {
        rig.android.off.add("summary")
        val first = alert(1, received = 1, chat = "-1")
        val second = alert(2, received = 2, chat = "-1")
        val third = alert(3, received = 3, chat = "-1")
        rig.post(first, second)
        rig.android.delay = { if (it == third.key.tag) SLOW_MS else 0 }
        rig.queue(listOf(third))
        rig.android.dismiss(first.key.tag)
        rig.android.dismiss(second.key.tag)
        rig.executor.runAll()
        rig.android.delay = { 0 }

        rig.missed(third)

        assertTrue(third.key.tag in rig.android.cancels)
        assertEquals(2, sounds(third.key.tag))
        assertTrue(rig.isShown(third))
    }

    // Known and left: an update made before a code was found, handed over after it, leaves the alert taken for no
    // code. Once it has given way, a missed alert for it posts it once more, with its sound.
    @Test
    fun aCodeCoveredByAnOlderUpdateSoundsAgainWhenFoundMissed() {
        val plain = alert(1, received = 1)
        val found = code(1, received = 1)
        rig.post(plain)
        rig.android.onAllowed = {
            rig.android.onAllowed = {}
            rig.poster.post(found, rig.done(found.key))
        }
        rig.poster.update(plain)
        rig.executor.runAll()
        rig.poster.update(found)
        rig.executor.runAll()
        summaryShowsAfter(SLOW_MS)
        rig.android.delay = { if (it == SUMMARY_TAG) SLOW_MS else 0 }
        val newer = (2L..9L).map { code(it, received = it) }
        rig.queue(newer)
        rig.executor.runAll()

        rig.missed(found)

        assertEquals(3, sounds(found.key.tag))
    }
}
