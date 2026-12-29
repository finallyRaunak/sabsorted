// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The process ends at step n, for every n, and a new one starts on the same files.

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import kotlin.concurrent.thread

private const val MOST_STEPS = 1_000
private const val TOO_LONG_NS = 5_000_000_000L
private const val LAST_WORDS_MS = 50L

/**
 * A dead process returns from nothing, so its thread is left behind: Room waits without end for a
 * transaction whose end failed too.
 */
private fun runUntilDone(
    steps: Steps,
    work: suspend () -> Unit,
) {
    var failure: Throwable? = null
    val process = thread(isDaemon = true) { failure = runCatching { runBlocking { work() } }.exceptionOrNull() }
    val deadline = System.nanoTime() + TOO_LONG_NS
    while (process.isAlive && !steps.dead) {
        check(System.nanoTime() < deadline) { "the work waits without end" }
        process.join(1)
    }
    process.join(LAST_WORDS_MS)
    if (!steps.dead) failure?.let { throw it }
}

/** Returns how many steps [work] takes, after [check] has run for a death at each of them. */
internal fun KeeperFixture.atEveryStep(
    prepare: () -> Unit,
    work: suspend (DatabaseKeeper) -> Unit,
    check: (String) -> Unit,
): Int {
    clear()
    prepare()
    val start = saved()
    for (n in 1..MOST_STEPS) {
        restore(start)
        val steps = Steps(n)
        val keeper = start(steps)
        runUntilDone(steps) { work(keeper) }
        if (!steps.dead) return steps.taken
        check("death at step $n")
    }
    error("the work never ends")
}

/** Every file of [left], by name, is in exactly one folder of `damaged` afterwards, as it was. */
internal fun KeeperFixture.atEveryStepOfSettingAside(left: () -> Map<String, ByteArray>): Int {
    var expected = emptyMap<String, ByteArray>()
    return atEveryStep(
        prepare = {
            fill()
            expected = left()
        },
        work = { keeper -> keeper.user { it.dao().info() } },
        check = { name ->
            val info = runBlocking { start().user { it.dao().info() } }

            assertNotNull(name, info)
            for ((file, bytes) in expected) {
                val kept = setAside().map { it.resolve(file) }.filter { it.isFile }
                assertEquals("$name, $file", 1, kept.size)
                assertArrayEquals("$name, $file", bytes, kept.single().readBytes())
            }
            assertEquals(name, NOW, phone.state.value.userDataSetAsideAt)
        },
    )
}
