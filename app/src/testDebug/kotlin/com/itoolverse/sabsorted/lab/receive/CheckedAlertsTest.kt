// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val NEVER = Long.MAX_VALUE / 2

class CheckedAlertsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val port = FakePort()
    private val queue = ArrayDeque<() -> Unit>()

    private val pending = mutableSetOf<String>()
    private var summaryFile = "summary"

    private fun alerts(protect: Boolean = true) =
        CheckedAlerts(
            port,
            Words,
            SummaryList(File(folder.root, summaryFile)),
            protect,
            background = { queue.add(it) },
            sleep = port::sleep,
            nanos = { port.nanos },
            pending = pending,
        )

    private fun runQueue() {
        while (queue.isNotEmpty()) queue.removeFirst()()
    }

    private fun other(tag: String) = alerts().post(tag, "sender", "text", LabChannel.OTHER).also { runQueue() }

    private fun code(tag: String) = alerts().post(tag, "sender", "text", LabChannel.CODES).also { runQueue() }

    private fun fill(
        count: Int,
        channel: LabChannel,
        prefix: String,
    ) = repeat(count) { port.notify(Outgoing("$prefix$it", 1, channel, "title", "text")) }

    @Test
    fun `a dropped alert is not reported as shown, and a code's wait stays short`() {
        port.limit = 0

        assertFalse(code("b"))
        assertTrue(port.nanos < 300_000_000)
        assertFalse(other("a"))
        assertTrue(port.cancelled.isEmpty())
    }

    @Test
    fun `without the protection a dropped alert counts as shown`() {
        port.limit = 0

        assertTrue(alerts(protect = false).post("a", "sender", "text", LabChannel.OTHER))
    }

    @Test
    fun `near the limit other messages go into one summary`() {
        repeat(45) { assertTrue(other("m$it")) }

        assertEquals(41, port.shown.size)
        assertEquals(5, port.summaryCount())
    }

    @Test
    fun `at the limit a code makes room by dropping the oldest other alert`() {
        code("first code")
        repeat(39) { other("m$it") }

        assertTrue(code("new code"))

        val tags = port.tags()
        assertTrue("new code" in tags && "first code" in tags && "m0" !in tags && "m1" in tags)
        assertEquals(1, port.summaryCount())
    }

    @Test
    fun `a listing within the first wait cancels nothing`() {
        fill(10, LabChannel.CODES, "c")
        fill(10, LabChannel.OTHER, "m")
        port.delay = 60_000_000

        assertTrue(code("late code"))
        assertTrue(alerts().lastCopy(1, "sender", List(3) { "piece" }))

        assertTrue(port.cancelled.isEmpty())
    }

    @Test
    fun `an unlisted code costs a few other alerts at any count, never a code or a last copy`() {
        fill(3, LabChannel.CODES, "c")
        fill(2, LabChannel.LAST_COPY, "l")
        fill(10, LabChannel.OTHER, "m")
        port.delay = NEVER

        assertFalse(code("new code"))

        assertEquals(listOf("m0", "m1", "m2"), port.cancelled)
    }

    @Test
    fun `a late listing costs one code for the alert and one for the summary, never the alert itself`() {
        fill(40, LabChannel.CODES, "c")
        port.delay = NEVER

        assertFalse(code("new code"))

        assertEquals(listOf("c0", "c1"), port.cancelled)
    }

    @Test
    fun `a cancelled alert still listed is not chosen or counted again`() {
        fill(40, LabChannel.OTHER, "m")
        port.slowCancel = true
        port.delay = NEVER

        assertFalse(code("code"))

        // The code's own three, each a different one; then one for the summary.
        assertEquals(listOf("m0", "m1", "m2"), port.cancelled.take(3))
        assertEquals(4, port.cancelled.size)
    }

    @Test
    fun `when codes fill every place the oldest gives way and is counted`() {
        fill(50, LabChannel.CODES, "c")

        assertTrue(code("newest"))

        assertEquals(listOf("c0", "c1"), port.cancelled)
        assertTrue("newest" in port.tags())
        assertEquals(2, port.summaryCount())
    }

    @Test
    fun `the same messages summarised again are not counted twice`() {
        fill(40, LabChannel.OTHER, "m")

        assertTrue(alerts().summary(listOf("a", "b")))
        assertTrue(alerts().summary(listOf("a", "b", "c")))

        assertEquals(3, port.summaryCount())
    }

    @Test
    fun `a dismissed summary starts again`() {
        alerts().summary(listOf("a", "b"))
        port.clear()

        alerts().summary(listOf("c"))

        assertEquals(1, port.summaryCount())
    }

    @Test
    fun `an update of a shown alert is no new one`() {
        repeat(40) { other("m$it") }

        assertTrue(other("m3"))

        assertEquals(null, port.summaryCount())
    }

    @Test
    fun `a last copy makes room at the limit`() {
        fill(49, LabChannel.OTHER, "m")

        assertTrue(alerts().lastCopy(2, "sender", List(3) { "piece" }))
        runQueue()

        assertEquals(3, port.tags().count { it == "LAST:2" })
        assertEquals(port.cancelled.size, port.summaryCount())
    }

    @Test
    fun `the group header Android adds counts but is never cancelled`() {
        port.notify(Outgoing("ranker_group", Int.MAX_VALUE, LabChannel.OTHER, "title", "text"))
        fill(38, LabChannel.OTHER, "m")

        assertTrue(other("m38"))
        assertEquals(null, port.summaryCount())
        assertTrue(code("code"))

        assertEquals(listOf("m0"), port.cancelled)
    }

    @Test
    fun `a late listing costs a bounded few other alerts`() {
        fill(1, LabChannel.CODES, "c")
        fill(39, LabChannel.OTHER, "m")
        port.notify(Outgoing("SUMMARY", 1, LabChannel.OTHER, "title", "text", 3))
        port.delay = NEVER

        assertFalse(code("new code"))

        assertEquals(listOf("m0", "m1", "m2"), port.cancelled)
    }

    @Test
    fun `a post not yet listed takes a place when a code makes room`() {
        fill(39, LabChannel.OTHER, "m")
        port.delay = NEVER
        alerts().postLater("unlisted", "sender", "text", LabChannel.OTHER) {}
        port.delay = 0

        assertTrue(alerts().post("code", "sender", "text", LabChannel.CODES))

        assertEquals(listOf("m0"), port.cancelled)
    }

    @Test
    fun `a post or a confirmation that throws is not left pending`() {
        val settled = mutableListOf<Boolean>()
        port.postingFails = true
        runCatching { alerts().postLater("a", "sender", "text", LabChannel.OTHER) { settled += it } }
        port.postingFails = false
        alerts().postLater("b", "sender", "text", LabChannel.OTHER) { settled += it }
        port.listingFails = true
        runQueue()

        assertEquals(emptySet<String>(), pending)
        assertEquals(listOf(false, false), settled)
    }

    @Test
    fun `a summary whose list cannot be written is not confirmed`() {
        File(folder.root, "blocked").writeText("a file, so nothing under it")
        summaryFile = "blocked/summary"
        fill(40, LabChannel.OTHER, "m")
        val settled = mutableListOf<Boolean>()

        assertFalse(alerts().summary(listOf("a")))
        alerts().postLater("b", "sender", "text", LabChannel.OTHER) { settled += it }
        runQueue()

        assertEquals(listOf(false), settled)
        assertEquals(null, port.summaryCount())
    }

    @Test
    fun `not allowed is not shown`() {
        port.allow = false

        assertFalse(other("a"))
        assertFalse(alerts().summary(listOf("a")))
    }

    @Test
    fun `removing a last copy cancels its pieces and no other alert`() {
        alerts().lastCopy(1, "sender", List(3) { "piece" })
        alerts().lastCopy(2, "sender", List(2) { "piece" })
        other("a")

        alerts().removeLastCopy(1, 3)

        assertEquals(listOf("LAST:2", "LAST:2", "a"), port.tags().sorted())
    }
}
