package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.PosterWorld
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SEEDS = 300

/** Beyond those, the ones that once showed a fault. */
private val SHOWED_A_FAULT =
    listOf(414, 820, 1326, 1992, 4937, 5804, 6308, 12580, 13168, 13466, 16468, 310756, 311862, 317134, 900796)

// Law 5 does not see an older code that waits taking a newer one's place: PosterLateTest does.

/** Faults known and left, by seed and law: each has to show still. */
private val KNOWN =
    mapOf(
        (212298 to 5) to "clear() does not reset `unshown`, so the places stay taken",
        // NewestAlerts, not used here, now puts the code back: what is left in the app is at most this one sound.
        (303676 to 4) to "a code covered by an older update is taken for none, and sounds again when found missed",
        (305571 to 4) to "a header taken down takes a child not yet listed with it, which sounds again",
    )

/**
 * Whatever happens, in any order, these hold:
 * 1. A message is noted as seen only if its alert was listed, a listed summary counted it, it was swiped away or
 *    it was held back.
 * 2. Every other one is not seen at the end.
 * 3. A sounding one that is seen has been heard.
 * 4. None sounds twice, but for a code found late, and once more in a new process if it was not seen.
 * 5. When all is quiet, the codes listed are the newest, and places are free for what comes next.
 * 6. The summary says how many it counts, and none of them has an alert of its own.
 * 7. A new code is with Android as soon as it is posted, while places are free.
 * 8. Every call is answered once.
 */
class PosterRandomTest {
    @Test
    fun whateverHappensTheLawsHold() {
        val faults = mutableListOf<Pair<Int, String>>()
        ((0 until SEEDS) + SHOWED_A_FAULT + KNOWN.keys.map { it.first }).forEach { seed ->
            val world = PosterWorld(seed)
            val thrown = runCatching { world.play() }.exceptionOrNull()
            thrown?.let { faults.add(seed to "law 0 seed $seed: threw $it ${it.stackTrace.take(5).toList()}") }
            world.faults.forEach { faults.add(seed to it) }
        }
        val shown = mutableSetOf<Pair<Int, Int>>()
        faults.removeAll { (seed, fault) ->
            val law = fault.removePrefix("law ").substringBefore(' ').toInt()
            (seed to law).let { it in KNOWN && shown.add(it).let { true } }
        }
        assertEquals("known faults that no longer show: see KNOWN", KNOWN.keys, shown)
        val report =
            faults.groupBy { it.second.substringBefore(" seed") }.toSortedMap().map { (law, found) ->
                "$law: ${found.map { it.first }.distinct().size} seeds, first " +
                    found.minBy { it.first }.second.take(900)
            }
        assertTrue(report.joinToString("\n", prefix = "\n"), faults.isEmpty())
    }
}
