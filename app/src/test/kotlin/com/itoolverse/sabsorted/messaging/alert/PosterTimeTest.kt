package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.Burst
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 300
private const val MARK_MS = 2_000L

/** Beyond those, the ones that once lost a code into a tray fuller than the poster knew. */
private val SHOWED_A_FAULT =
    listOf(
        535,
        684,
        850,
        981,
        1283,
        1291,
        1298,
        1528,
        1607,
        2289,
        2297,
        2627,
        2630,
        3069,
        3217,
        4303,
        5129,
        5417,
        5515,
    )

/**
 * Every code is listed within its time, whatever notes are owed, each taking two seconds: trays with places, full
 * ones, ones fuller than the poster knows, and posts that Android loses once.
 *
 * Also after a process start, and with the summary off, where a mark is read in place of a note.
 *
 * With no note under way at the post: at once into a free place; one second more for a lost post; a note for each
 * code that finds no place, and three seconds in all where the poster did not know the tray to be full. A note
 * under way adds its own time. No note of another alert is written before the codes are listed, but for those
 * that give way. After a process start, half a second more: the tray is not yet known.
 */
class PosterTimeTest {
    private class Play(
        seed: Int,
    ) {
        private val random = Random(seed)
        private val limit = if (random.nextBoolean()) 25 else 50
        private val rig = AlertRig(limit)
        private val count = random.nextInt(1, 11)
        private val codes = (1L..count).map { code(100 + it, received = 100 + it) }
        private val isUnknownFull = random.nextInt(3) == 0
        private val isUnderWay = random.nextBoolean()

        /** Full enough that codes find no place, or with places to spare for all of them. */
        private val before = if (random.nextBoolean()) limit + 5 else random.nextInt(count, limit / 2)
        private val owed = random.nextInt(0, if (limit == 25) 6 else 20)
        private val lost = mutableSetOf<String>()

        // Drawn apart, so that a seed stays the play it was.
        private val apart = Random(seed.inv())
        private val isRestarted = apart.nextInt(3) == 0
        private val isSummaryOff = apart.nextInt(3) == 0

        private var start = 0L
        private var isPosted = false
        private var isQueued = false
        private var needRoom = 0
        private var others = 0
        private var given = 0

        private fun postCodes() {
            isPosted = true
            start = rig.clock.now()
            val free = rig.android.limit - rig.android.taken
            needRoom = maxOf(0, count - free)
            rig.queue(codes)
        }

        private fun fault(): String? {
            rig.post(*rig.ordinary(1L..before).toTypedArray())
            if (isRestarted) rig.restart()
            if (isSummaryOff) rig.android.off.add("summary")
            // A mark is as slow to read as to write.
            rig.marks.onRead = { rig.clock.advance(MARK_MS) }
            val once = codes.filter { random.nextInt(4) == 0 }.map { it.key.tag }.toMutableSet()
            lost.addAll(once)
            rig.android.drops = { once.remove(it) }
            rig.marks.onSet = { tag, seen ->
                if (isPosted && codes.any { !rig.android.holds(it.key.tag) }) {
                    if (seen) others++ else given++
                }
                if (!isPosted && isUnderWay && isQueued) postCodes()
                rig.clock.advance(MARK_MS)
            }
            rig.queue((200L..200L + owed).map { alert(it, received = it) })
            isQueued = true
            // The phone keeps no more than it holds now.
            if (isUnknownFull) rig.android.limit = rig.android.size
            if (!isUnderWay) postCodes()
            rig.executor.runAll()
            if (!isPosted) {
                postCodes()
                rig.executor.runAll()
            }
            return check()
        }

        private fun bound(): Long {
            val running = if (isUnderWay) MARK_MS else 0
            val loss = if (lost.isEmpty()) 0L else 1_000L
            val room =
                when {
                    needRoom == 0 -> {
                        loss
                    }

                    // One code may take two notes where the tray was not known to be full. A post Android
                    // loses once that place is made takes a note and a wait more.
                    isUnknownFull -> {
                        maxOf(needRoom, 2) * MARK_MS + (if (count == 1) 1_500L else 3_000L) +
                            lost.size * (MARK_MS + 500)
                    }

                    else -> {
                        needRoom * MARK_MS + loss
                    }
                }
            // A new process knows nothing of the tray until its worker has looked: what is full is found by a
            // post that is lost.
            val unseen = if (isRestarted && needRoom > 0) 500L else 0L
            return running + room + unseen
        }

        private fun check(): String? {
            // What Android keeps may be too little for them all; then every place that could go went to codes.
            val listedFor = codes.map { rig.android.listedFor(it.key.tag) }
            val missing = codes.indices.filter { listedFor[it] == null }
            if (missing.isNotEmpty()) return "missing ${missing.map { codes[it].key.tag }} ${facts()}"
            val took = listedFor.maxOf { rig.clock.now() - it!! - start }
            return when {
                took > bound() -> "took $took ms of ${bound()} ${facts()}"
                others > 0 -> "$others notes of others first ${facts()}"
                given > mostGiven() -> "$given notes of those giving way ${facts()}"
                else -> null
            }
        }

        private fun mostGiven() = maxOf(needRoom, 2) + if (isUnknownFull) lost.size else 0

        private fun facts() =
            "limit $limit, $count codes, $before before, $owed owed, unknown $isUnknownFull, " +
                "under way $isUnderWay, lost ${lost.size}, need $needRoom, restarted $isRestarted, summary off $isSummaryOff"

        fun found() = fault()
    }

    @Test
    fun everyCodeIsListedInItsTime() {
        val faults =
            ((0 until SEEDS) + SHOWED_A_FAULT).mapNotNull { seed ->
                Play(seed).found()?.let { "seed $seed: $it" }
            }

        assertEquals("${faults.size} seeds", emptyList<String>(), faults.take(5))
    }

    // Codes faster than notes of two seconds can be written: the newest are listed. With the summary off, each that
    // is heard is heard within two notes and 1.5 s; with one that does not show, every give-way costs a note until
    // it is given up, and more time. One left unheard came while a note or a give-way was under way, and newer
    // ones took the places. How many, and how long, is pinned here.
    @Test
    fun aBurstOfCodesIntoAFewPlacesIsHeardInItsTime() {
        val off = 2 * MARK_MS + 1_500
        val unshowable = 11_000L
        val faults =
            listOf(
                Case(100, false, 6, off),
                Case(100, true, 15, unshowable),
                Case(700, false, 0, off),
                Case(700, true, 11, unshowable),
                Case(1_500, false, 0, off),
                Case(1_500, true, 6, unshowable),
            ).mapNotNull(::burstFault)

        assertEquals(emptyList<String>(), faults)
    }

    private class Case(
        val everyMs: Long,
        val isUnshowable: Boolean,
        val mayGoUnheard: Int,
        val mayTakeMs: Long,
    )

    private fun burstFault(case: Case): String? {
        val burst = Burst(case.everyMs, case.isUnshowable, MARK_MS).play()
        val longest = burst.heardAfter.values.max()
        val isWell =
            burst.unheard.size <= case.mayGoUnheard && longest <= case.mayTakeMs && burst.newestMissing.isEmpty()
        return "${case.everyMs} ${case.isUnshowable}: ${burst.unheard.size} unheard, longest $longest"
            .takeUnless { isWell }
    }
}
