// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.repository.Kept
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

private const val LIMIT_MS = 2_000L

class ChangeSignalsTest {
    private var unregistered = 0

    @Test
    fun aChangeIsAnnouncedAndTheCallbackIsTakenBack() =
        runBlocking {
            var announce: () -> Unit = {}
            val changes = changeSignals { Registration({ announce = it }) { unregistered++ } }
            val job =
                launch {
                    withTimeout(LIMIT_MS) { assertEquals(1, changes.take(1).toList().size) }
                }
            repeat(10) { yield() }

            announce()
            job.join()

            assertEquals(1, unregistered)
        }

    /** A list that is shared stays only while something will say that it is old. */
    @Test
    fun nothingIsKeptWhenTheSignalCannotBeRegistered() =
        runBlocking {
            val changes = changeSignals { Registration({ throw SecurityException("made up") }) { unregistered++ } }
            val kept = Kept<Int>()
            var reads = 0
            val watching = launch { kept.watching(changes).collect() }
            repeat(10) { yield() }

            kept.get(null) { ++reads }
            kept.get(null) { ++reads }

            assertEquals(2, reads)
            watching.cancel()
        }
}
