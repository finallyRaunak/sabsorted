// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Random sequences of what a phone, a person and the app do, run over the real data layer, with a simple model
// beside it of what must hold after every step: nothing is lost, hidden or moved to another message.
//
// A few seeds run each time. For a long run set the system property, or the environment variable, as
// sequence.seeds / SEQUENCE_SEEDS (how many), sequence.from / SEQUENCE_FROM (the first),
// sequence.threads / SEQUENCE_THREADS, sequence.out / SEQUENCE_OUT (a file for the report) and
// sequence.dump / SEQUENCE_DUMP. A failure is told with its seed and its steps, cut down to what is needed.
//
// A long run tells a few sequences in a thousand: ways to the limits of unread parts and of texts changed in
// place (docs/data-model.md). Judge each by its steps.

package com.itoolverse.sabsorted.data.sequence

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

private const val SEEDS = 30
private const val THREADS = 4
private const val SHRUNK_OF_A_RULE = 3
private const val HOURS = 3L

private fun setting(name: String): String? =
    System.getProperty("sequence.$name") ?: System.getenv("SEQUENCE_${name.uppercase()}")

class SequenceTest {
    private val out = setting("out")?.let(::File)
    private val perRule = ConcurrentHashMap<String, AtomicInteger>()
    private val failed = ConcurrentHashMap<Int, String>()

    @Test
    fun nothingIsLostHiddenOrMovedByAnySequence() {
        val from = setting("from")?.toInt() ?: 0
        val count = setting("seeds")?.toInt() ?: SEEDS
        val pool = Executors.newFixedThreadPool(setting("threads")?.toInt() ?: THREADS)
        out?.writeText("")
        (from until from + count).forEach { seed -> pool.execute { judge(seed) } }
        pool.shutdown()
        check(pool.awaitTermination(HOURS, TimeUnit.HOURS)) { "the sequences did not end" }
        say("SEEDS $count from $from, FAILED ${failed.size}")
        assertEquals("sequences that broke a rule", emptyMap<Int, String>(), failed.toSortedMap())
    }

    @Synchronized
    private fun say(text: String) {
        out?.appendText(text + "\n")
    }

    @Suppress("TooGenericExceptionCaught") // A fault of the test itself is a failure too.
    private fun judge(seed: Int) {
        try {
            val ops = sequenceOf(seed)
            val wrong = run(seed, ops) ?: return
            val rule = wrong.second.rule
            var told = "${wrong.second.message}"
            if (perRule.getOrPut(rule) { AtomicInteger() }.incrementAndGet() <= SHRUNK_OF_A_RULE) {
                val few = shrink(seed, ops.take(wrong.first + 1), rule)
                val last = run(seed, few, setting("dump") != null)
                told += "\n   now ${last?.second?.message}\n   " + few.joinToString("\n   ")
            }
            failed[seed] = told
            say("seed $seed: $told")
        } catch (thrown: Throwable) {
            failed[seed] = "test fault $thrown"
            say("seed $seed: test fault $thrown ${thrown.stackTrace.take(5)}")
        }
    }
}
