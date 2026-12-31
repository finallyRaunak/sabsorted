package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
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
