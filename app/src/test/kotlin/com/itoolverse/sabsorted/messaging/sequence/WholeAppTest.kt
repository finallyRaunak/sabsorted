package com.itoolverse.sabsorted.messaging.sequence

import org.junit.Assert.fail
import org.junit.Test

private const val SEEDS = 30

/** The fixed seeds are short, to stay quick; each of many seeds is a whole run. */
private const val SHORT = 20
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
}
