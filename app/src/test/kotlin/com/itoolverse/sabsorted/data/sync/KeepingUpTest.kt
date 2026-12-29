// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepingUpTest {
    private val done = mutableListOf<String>()
    private val changes = MutableSharedFlow<Unit>()
    private var isStartComplete = true
    private var hold: CompletableDeferred<Unit>? = null

    private fun TestScope.keepingUp() =
        KeepingUp(
            app = backgroundScope,
            start = {
                done += "start"
                hold?.await()
                done += "started"
                isStartComplete
            },
            opened = { done += "opened" },
            changed = { done += "changed" },
            changes = { changes },
        )

    @Test
    fun theFirstOpeningStartsAndLaterOnesBringInStep() =
        runTest {
            val keeping = keepingUp()
            repeat(2) {
                val open = launch { keeping.whileOpen() }
                runCurrent()
                open.cancel()
            }

            assertEquals(listOf("start", "started", "opened"), done)
        }

    @Test
    fun aStartThatDidNotDoAllIsMadeAgainAtTheNextOpening() =
        runTest {
            val keeping = keepingUp()
            isStartComplete = false
            repeat(2) {
                val open = launch { keeping.whileOpen() }
                runCurrent()
                open.cancel()
            }

            assertEquals(listOf("start", "started", "start", "started"), done)
        }

    @Test
    fun aStartGoesOnWhenTheAppIsClosed() =
        runTest {
            val held = CompletableDeferred<Unit>().also { hold = it }
            val open = launch { keepingUp().whileOpen() }
            runCurrent()
            open.cancel()
            held.complete(Unit)
            runCurrent()

            assertEquals(listOf("start", "started"), done)
        }

    @Test
    fun changesDuringTheStartAreTakenInOnceAfterIt() =
        runTest {
            val held = CompletableDeferred<Unit>().also { hold = it }
            val open = launch { keepingUp().whileOpen() }
            runCurrent()
            repeat(3) { changes.emit(Unit) }
            runCurrent()
            assertEquals(listOf("start"), done)

            held.complete(Unit)
            runCurrent()
            assertEquals(listOf("start", "started", "changed"), done)

            changes.emit(Unit)
            runCurrent()
            assertEquals(listOf("start", "started", "changed", "changed"), done)
            open.cancel()
        }
}
