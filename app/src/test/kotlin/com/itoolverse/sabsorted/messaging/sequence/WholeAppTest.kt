package com.itoolverse.sabsorted.messaging.sequence

import org.junit.Assert.fail
import org.junit.Test

private const val SEEDS = 30

/** The fixed seeds are short, to stay quick; each of many seeds is a whole run. */
private const val SHORT = 12
private const val LONG = 40

/**
 * Receiving, sending, pictures, alerts and the data layer in one app over one phone, joined as the modules join
 * them, with the process ending inside any of it. For many seeds: WHOLE_APP_SEEDS=<count> and WHOLE_APP_FIRST.
 */
class WholeAppTest {
    @Test
    fun theLawsHoldWhateverHappensInWhateverOrder() {
        val first = System.getenv("WHOLE_APP_FIRST")?.toInt() ?: 0
        val count = System.getenv("WHOLE_APP_SEEDS")?.toInt() ?: SEEDS
        val length = if (System.getenv("WHOLE_APP_SEEDS") == null) SHORT else LONG
        val failures = sortedMapOf<String, MutableList<Int>>()
        val started = System.currentTimeMillis()
        for (seed in first until first + count) {
            val broken = run(seed, steps(seed, length)) ?: continue
            failures.getOrPut(broken.law) { mutableListOf() } += seed
        }
        println("$count seeds from $first in ${System.currentTimeMillis() - started} ms")
        if (failures.isEmpty()) return
        val report =
            failures.entries.joinToString("\n\n") { (law, seeds) ->
                val shortest = seeds.take(3).map { it to shrink(it, law, steps(it, length)) }.minBy { it.second.size }
                "$law: ${seeds.size} seeds ${seeds.take(20)}\n" + story(shortest.first, shortest.second)
            }
        fail(report)
    }

    /** Sequences that each showed a fault put into the app, which the short seeds can pass by. */
    @Test
    fun theLawsHoldInTheSequencesThatHaveCaughtAFault() {
        val cases =
            mapOf(
                "a message without sound" to (5000 to listOf(Step(Kind.SMS, 70, 791, 0))),
                "a code held back by a spam mark" to
                    (
                        5218 to
                            listOf(
                                Step(Kind.NOTICE, 974, 134, 0),
                                Step(Kind.SMS, 917, 144, 0),
                                Step(Kind.RULE, 365, 476, 0),
                            )
                    ),
                "a code alerted only after sorting" to
                    (5254 to listOf(Step(Kind.DATABASE, 104, 604, 9), Step(Kind.SMS, 951, 306, 0))),
                "a notice deleted before its message is written" to
                    (
                        5059 to
                            listOf(
                                Step(Kind.NOTICE, 132, 889, 0),
                                Step(Kind.STORAGE, 122, 254, 0),
                                Step(Kind.FETCH_ANSWER, 356, 715, 0),
                            )
                    ),
                "a lifted block left in the alert file" to
                    (5258 to listOf(Step(Kind.RULE, 893, 132, 0), Step(Kind.RULE, 170, 515, 0))),
            )
        cases.forEach { (name, case) ->
            val (seed, steps) = case
            run(seed, steps)?.let { fail("$name: " + story(seed, steps)) }
        }
    }
}
