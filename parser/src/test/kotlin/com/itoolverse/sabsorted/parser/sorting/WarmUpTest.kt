// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

private const val SLOW_START = 10_000_000_000L
private const val THREADS = 4

class WarmUpTest {
    @Test
    fun `warming takes nothing from the limit of the first message`() {
        val now = AtomicLong()
        val sorter = MessageSorter(lazyOf(LIST), { now.get() }, Once { now.addAndGet(SLOW_START) })
        val result = sorter.sort(message(SERVICE, "482915 is your OTP."))
        assertEquals(Reason.OTP_FOUND, result.reason)
        assertEquals(SLOW_START, now.get())
    }

    @Test
    fun `warming happens once, also from several threads`() {
        val runs = AtomicInteger()
        val sorter = MessageSorter(lazyOf(LIST), { 0L }, Once { runs.incrementAndGet() })
        val threads = List(THREADS) { thread { sorter.warmUp() } }
        threads.forEach { it.join() }
        sorter.sort(message(SERVICE, "Hello."))
        assertEquals(1, runs.get())
    }

    @Test
    fun `the quick check does not warm`() {
        val runs = AtomicInteger()
        MessageSorter(lazyOf(LIST), { 0L }, Once { runs.incrementAndGet() })
            .quickCheck(SERVICE, "Hello.", ARRIVAL, ZONE)
        assertEquals(0, runs.get())
    }

    @Test
    fun `warming never throws`() {
        MessageSorter(lazyOf(LIST), { 0L }, Once { error("It broke.") }).warmUp()
        MessageSorter().warmUp()
    }

    @Test
    fun `the clock is not looked at after the last finder`() {
        var now = 0L
        val limit = TimeLimit { now }
        val found =
            limit.last {
                now = SLOW_START
                1
            }
        assertEquals(1, found)
        assertThrows(OutOfTime::class.java) { limit.step { 1 } }
    }
}
