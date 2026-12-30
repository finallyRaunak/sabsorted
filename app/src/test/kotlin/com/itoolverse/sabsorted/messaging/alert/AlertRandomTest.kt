package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 300
private const val TURNS = 30

/** Whatever happens, in any order. */
class AlertRandomTest {
    private class Run(
        val seed: Int,
    ) {
        private val random = Random(seed)

        /** Without lost listings, failing writes or switched off channels the order of the codes is exact. */
        private val isCalm = seed % 2 == 0
        val rig = AlertRig(random.nextInt(4, 9))
        private val alerts = mutableListOf<NewAlert>()
        private val dismissed = mutableSetOf<String>()
        private var calls = 0
        private var next = 1L
        private val slow = mutableMapOf<String, Long>()
        private val lost = mutableSetOf<String>()
        private var failing = false

        /** The note of these failed once, so after a new process nobody knows they were heard. */
        private val unnoted = mutableSetOf<String>()

        init {
            rig.android.delay = { slow[it] ?: 0 }
            rig.android.drops = { it in lost }
            rig.marks.onSet = { tag, seen ->
                if (failing && random.nextInt(3) == 0) {
                    if (seen) unnoted.add(tag)
                    error("made-up failure")
                }
                if (random.nextInt(8) == 0) rig.clock.pause(2_000)
                if (seen) assertTold(tag)
            }
        }

        // Seen means the person was told: by the alert, by a listed summary, or they dismissed it.
        private fun assertTold(tag: String) {
            val isCounted =
                rig.android.summaryCount != null &&
                    rig.file
                        .read()
                        .counted
                        .any { it.tag == tag }
            // With the summary off, one handed over to sound and then removed counts as heard, listed or not. That
            // goes for one the phone lost below its stated limit too, which nothing can tell apart.
            val isSummaryOff = "summary" in rig.android.off || "permission" in rig.android.off
            val isTakenAsHeard = isSummaryOff && (tag in rig.android.sounds || tag in lost)
            val isTold =
                tag in rig.android.tags || tag in rig.android.everListed || isCounted || tag in dismissed ||
                    tag in rig.android.sounds || isTakenAsHeard
            assertTrue("seed $seed: $tag marked seen", isTold)
        }

        private fun post(isMissed: Boolean) {
            val id = next++
            val alert = if (random.nextBoolean()) code(id, received = id) else alert(id, received = id)
            alerts.add(alert)
            if (random.nextInt(4) == 0) slow[alert.key.tag] = random.nextLong(100, 4_000)
            if (!isCalm && random.nextInt(8) == 0) lost.add(alert.key.tag)
            send(alert, isMissed)
        }

        private fun send(
            alert: NewAlert,
            isMissed: Boolean,
        ) {
            calls++
            val done = rig.done(alert.key)
            if (isMissed) rig.poster.postMissed(alert, done) else rig.poster.post(alert, done)
        }

        private fun swipe() {
            val tag =
                rig.android.tags
                    .filter { !it.startsWith(HEADER_PREFIX) }
                    .randomOrNull(random) ?: return
            val counted =
                if (tag == SUMMARY_TAG) {
                    rig.file
                        .read()
                        .counted
                        .map { it.tag }
                } else {
                    listOf(tag)
                }
            dismissed.addAll(counted)
            rig.android.dismiss(tag)
            // Android sends the delete intent. It is left out only for what needs none: what is noted already.
            val isNoted = alerts.any { it.key.tag == tag && rig.isSeen(it) }
            if (!isNoted || random.nextBoolean()) rig.poster.dismissed(tag)
        }

        private fun switch() {
            val channel = listOf("codes", "other", "summary", "permission").random(random)
            if (!rig.android.off.remove(channel)) rig.android.off.add(channel)
        }

        private fun newProcess() {
            rig.executor.runAll()
            rig.clock.pause(10_000)
            rig.restart()
            alerts.filterNot(rig::isSeen).forEach { send(it, isMissed = true) }
        }

        fun play() {
            repeat(TURNS) {
                when (random.nextInt(12)) {
                    in 0..5 -> post(isMissed = false)
                    6 -> post(isMissed = true)
                    7 -> swipe()
                    8 -> if (!isCalm) switch()
                    9 -> if (!isCalm) failing = !failing
                    10 -> newProcess()
                    else -> rig.executor.runAll()
                }
                if (random.nextBoolean()) rig.executor.runAll()
            }
            failing = false
            rig.android.off.clear()
            rig.executor.runAll()
            check()
        }

        private fun check() {
            assertEquals("seed $seed: answers", calls, rig.ends.values.sumOf { it.size })
            val twice =
                alerts.map { it.key.tag }.distinct().filter { tag ->
                    tag !in unnoted &&
                        rig.android.sounds.count { it == tag } > 1
                }
            assertEquals("seed $seed: sounded twice", emptyList<String>(), twice)
            if (!isCalm) return
            val codes = alerts.filter { it.channel == com.itoolverse.sabsorted.parser.AlertChannel.CODES }
            val showing = codes.filter(rig::isShown)
            val oldest = showing.minOfOrNull { it.listDateMs } ?: return
            val missing = codes.filter { it.listDateMs > oldest && !rig.isShown(it) && it.key.tag !in dismissed }
            assertEquals("seed $seed: a newer code is missing", emptyList<AlertKey>(), missing.map { it.key })
        }
    }

    @Test
    fun whateverHappensTheRulesHold() {
        repeat(SEEDS) { Run(it).play() }
    }
}
