// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val TEXT = "made-up"

class UndoHoldTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private val bench by lazy { SendBench(folder.root) }
    private val hold by lazy { UndoHold(NUMBER, bench.sender) { delay, run -> timers += delay to run } }

    // The person types, which saves the draft, then taps Send.
    private fun type(
        text: String = TEXT,
        seconds: Int = 5,
    ): Boolean {
        bench.store.edit { drafts[NUMBER] = text }
        return hold.start(seconds)
    }

    private fun handedOver() = bench.platform.calls.count { it.startsWith("send") }

    private fun fire(late: Long = 0) {
        val (delay, run) = timers.single()
        bench.platform.now += delay + late
        run()
    }

    @Test
    fun `the timer hands over once, after which undo and leaving do nothing`() {
        type()
        assertEquals(5_000L, timers.single().first)
        assertEquals(0, handedOver())

        fire()
        hold.undo()
        hold.left()

        assertEquals(1, handedOver())
        assertNull(bench.draft())
    }

    @Test
    fun `undo wins over a later timer and leaving`() {
        type()

        hold.undo()
        fire()
        hold.left()

        assertEquals(0, handedOver())
        assertEquals(TEXT, bench.draft())
        assertEquals(1, bench.values(LabStep.DRAFT_SAVED).size)
    }

    @Test
    fun `leaving saves the draft and hands nothing over`() {
        type()

        hold.left()
        assertEquals(TEXT, bench.draft())
        fire()
        hold.undo()

        assertEquals(0, handedOver())
        assertEquals(TEXT, bench.draft())
        assertTrue(bench.records().isEmpty())
    }

    @Test
    fun `leaving takes back every waiting send, the first first`() {
        type("one")
        type("two")

        hold.left()

        assertEquals("one\ntwo", bench.draft())
    }

    @Test
    fun `a timer up to 30 s late still sends`() {
        type()

        fire(late = 30_000)

        assertEquals(1, handedOver())
    }

    @Test
    fun `a timer over 30 s late sends nothing`() {
        type()

        fire(late = 30_001)

        assertEquals(0, handedOver())
        assertEquals(SendState.FAILED, bench.records().single().state)
        assertEquals(Reason.LATE, bench.records().single().reason)
    }

    @Test
    fun `no undo time hands over at once`() {
        type(seconds = 0)

        assertEquals(1, handedOver())
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `a send that cannot be saved keeps the draft`() {
        bench.store.edit { drafts[NUMBER] = TEXT }
        bench.failWrites = true

        assertTrue(!hold.start(0))

        assertEquals(TEXT, bench.draft())
        assertEquals(0, handedOver())
    }

    @Test
    fun `two taps give one send, with no undo time`() {
        assertTrue(type(seconds = 0))

        assertTrue(!hold.start(0))

        assertEquals(1, handedOver())
        assertEquals(1, bench.records().size)
    }

    @Test
    fun `two taps give one send, with an undo time`() {
        assertTrue(type())

        assertTrue(!hold.start(5))
        timers.forEach { (_, run) -> run() }

        assertEquals(1, handedOver())
        assertEquals(1, bench.records().size)
    }

    @Test
    fun `no draft, no send`() {
        assertTrue(!hold.start(0))

        assertTrue(bench.platform.calls.isEmpty())
        assertTrue(bench.records().isEmpty())
    }
}
