// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later
package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class KeepingUpTest {
    private val done = mutableListOf<String>()
    private val changes = MutableSharedFlow<Unit>()
    private val lost = MutableSharedFlow<Unit>()
    private var changesNow: () -> Flow<Unit> = { changes }
    private var hold: CompletableDeferred<Unit>? = null
    private var failure: Exception? = null

    private fun TestScope.keepingUp() =
        KeepingUp(
            app = backgroundScope,
            opened = {
                done += "start"
                hold?.await()
                failure?.let { throw it }
                done += "started"
            },
            changed = {
                done += "changed"
                failure?.let { throw it }
            },
            changes = { changesNow() },
            lost = lost,
        )

    @Test
    fun everyOpeningBringsAllUpToDate() =
        runTest {
            val keeping = keepingUp()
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

    @Test
    fun anIndexLostWhileTheAppIsOpenStartsAnew() =
        runTest {
            val open = launch { keepingUp().whileOpen() }
            runCurrent()
            lost.emit(Unit)
            changes.emit(Unit)
            runCurrent()

            assertEquals("start", done[2])
            open.cancel()
        }

    @Test
    fun workThatFailsStopsNothing() =
        runTest {
            failure = IOException()
            val open = launch { keepingUp().whileOpen() }
            runCurrent()
            changes.emit(Unit)
            runCurrent()
            changes.emit(Unit)
            runCurrent()

            assertEquals(listOf("start", "changed", "changed"), done)
            open.cancel()
        }

    @Test
    fun aWatchThatFailsStopsNothingElse() =
        runTest {
            changesNow = { flow { throw IOException() } }
            val open = launch { keepingUp().whileOpen() }
            runCurrent()
            lost.emit(Unit)
            runCurrent()

            assertEquals(listOf("start", "started", "start", "started"), done)
            open.cancel()
        }
}
