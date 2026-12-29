// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val CODE = "Your OTP is 123456. Made up."

/** Android keeps 25 alerts of an app on some versions and 50 on others; a phone may keep fewer. */
class LimitTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val queue = ArrayDeque<() -> Unit>()
    private val summaryFile by lazy { File(folder.root, "summary") }
    private var sent = 0

    private class Device(
        val port: FakePort,
        val phone: Phone,
        val alerts: CheckedAlerts,
    )

    private val late = mutableListOf<Pair<String, List<String>>>()

    /** A phone that keeps [kept] alerts, under an app that expects [expected]. */
    private fun device(
        kept: Int,
        expected: Int = kept,
    ): Device {
        val port = FakePort(kept, grouped = true)
        val phone = Phone(folder.root)
        val events =
            object : AlertEvents {
                override fun uncovered(tags: List<String>) =
                    uncover(tags, phone.store, listOf(phone.held, phone.reserve))

                override fun late(
                    tag: String,
                    gaveWay: List<String>,
                ) {
                    late += tag to gaveWay
                }
            }
        val alerts =
            CheckedAlerts(
                port,
                Words,
                SummaryList(summaryFile),
                limit = expected,
                events = events,
                background = { queue.add(it) },
                sleep = port::sleep,
                nanos = { port.nanos },
            )
        return Device(port, phone, alerts)
    }

    private fun Device.deliver(body: String): Long {
        sent++
        phone.handler(alerts).handle(sms("$body $sent", sentAt = NOW - sent))
        return sent.toLong()
    }

    private fun Device.lastCopy(pieces: Int) = alerts.lastCopy(NOW - DAY, "sender", List(pieces) { "piece" })

    private fun runQueue() {
        while (queue.isNotEmpty()) queue.removeFirst()()
    }

    private fun Device.listed(rowId: Long) = port.tags().any { it.startsWith("SMS:$rowId:") }

    private fun Device.assertCovered() {
        val counted = if ("SUMMARY" in port.tags()) summaryFile.readLines().drop(1) else emptyList()
        val uncovered =
            phone.store.rows
                .filter { row -> row.seen && !listed(row.id) && counted.none { it.startsWith("SMS:${row.id}:") } }
                .map { it.id }
        assertEquals("seen but not covered", emptyList<Long>(), uncovered)
        assertTrue(port.shown.size <= port.limit)
    }

    private fun Device.burstThenCode() {
        repeat(59) { deliver("made up note") }
        deliver(CODE)
        runQueue()
    }

    private fun Device.oneByOneThenCode() {
        repeat(59) {
            deliver("made up note")
            runQueue()
        }
        deliver(CODE)
        runQueue()
    }

    private fun check(
        kept: Int,
        expected: Int = kept,
        send: Device.() -> Unit,
    ) {
        val device = device(kept, expected)
        device.send()

        assertTrue("the code shows", device.listed(60))
        device.assertCovered()
    }

    /** Messages and codes by turns of [pattern] ('c' is a code, 'l' the last copy), each one checked. */
    private fun mix(
        pattern: String,
        kept: Int,
        expected: Int,
    ) {
        queue.clear()
        summaryFile.delete()
        sent = 0
        val device = device(kept, expected)
        var copy = false
        repeat(70) {
            val kind = pattern[it % pattern.length]
            if (kind == 'l' && !copy) {
                copy = true
                assertTrue("the last copy shows", device.lastCopy(1))
            } else if (kind == 'c') {
                val id = device.deliver(CODE)
                assertTrue("$pattern at $kept of $expected: code $id shows", device.listed(id))
            } else if (kind == 'm') {
                device.deliver("made up note")
            }
            runQueue()
            device.assertCovered()
            if (copy) assertTrue("the last copy stays", device.port.tags().any { tag -> tag.startsWith("LAST:") })
        }
    }

    @Test
    fun `the limit is 25 on Android 10 and 11 and 50 otherwise`() {
        assertEquals(listOf(50, 25, 25, 50), listOf(28, 29, 30, 31).map(::alertLimit))
    }

    @Test
    fun `at 25 a code shows after a burst`() = check(25) { burstThenCode() }

    @Test
    fun `at 25 a code shows after many messages`() = check(25) { oneByOneThenCode() }

    @Test
    fun `at 50 a code shows after a burst`() = check(50) { burstThenCode() }

    @Test
    fun `at 50 a code shows after many messages`() = check(50) { oneByOneThenCode() }

    @Test
    fun `under a lower limit than expected a code shows after a burst`() = check(10, 50) { burstThenCode() }

    @Test
    fun `under a lower limit than expected a code shows after many messages`() = check(10, 50) { oneByOneThenCode() }

    @Test
    fun `the newest code shows and nothing seen is uncovered, whatever the mix and the limit`() {
        for ((kept, expected) in listOf(3 to 50, 10 to 50, 25 to 25, 50 to 50, 10 to 25)) {
            for (pattern in listOf("c", "m", "mc", "ccm", "mmmmmmmmmmc", "cccccccccccm", "lc", "ccml", "mmlccc")) {
                mix(pattern, kept, expected)
            }
        }
    }

    @Test
    fun `with only codes showing the oldest gives way to the newest and is counted`() {
        val device = device(10, 50)

        repeat(12) {
            val id = device.deliver(CODE)
            runQueue()
            assertTrue(device.listed(id))
        }

        assertTrue(!device.listed(1) && "SUMMARY" in device.port.tags())
        device.assertCovered()
    }

    @Test
    fun `one ordinary alert among codes gives way, and the summary takes the oldest code's place`() {
        val device = device(3, 50)
        device.deliver(CODE)
        device.deliver("made up note")
        device.deliver(CODE)
        runQueue()

        val newest = device.deliver(CODE)
        runQueue()

        assertEquals(listOf(false, false, true, true), (1L..4L).map { device.run { listed(it) } })
        assertTrue(device.listed(newest) && "SUMMARY" in device.port.tags())
        assertTrue(
            device.phone.store.rows
                .all { it.seen },
        )
        device.assertCovered()
    }

    @Test
    fun `no code gives way to a summary that has nothing seen to cover`() {
        val device = device(2, 50)
        device.deliver(CODE)
        device.deliver(CODE)
        runQueue()

        device.deliver("made up note")
        runQueue()

        assertTrue(device.port.cancelled.isEmpty())
        assertEquals(
            false,
            device.phone.store.rows
                .last()
                .seen,
        )
    }

    @Test
    fun `what nothing can cover goes back to unseen`() {
        val device = device(1, 50)
        device.deliver(CODE)
        runQueue()

        val newest = device.deliver(CODE)
        runQueue()

        assertTrue(device.listed(newest))
        assertEquals(
            listOf(false, true),
            device.phone.store.rows
                .map { it.seen },
        )
        device.assertCovered()
    }

    @Test
    fun `a code that cannot show is counted in a showing summary and stays unseen`() {
        val device = device(3, 50)
        device.alerts.summary(listOf("earlier"))
        assertTrue(device.lastCopy(2))

        device.deliver(CODE)
        runQueue()

        assertEquals(
            false,
            device.phone.store.rows
                .single()
                .seen,
        )
        assertEquals(2, device.port.summaryCount())
        assertTrue(device.port.cancelled.isEmpty())
    }

    @Test
    fun `a listing later than the first wait is told with what gave way for it`() {
        val device = device(50)
        repeat(3) { device.deliver("made up note") }
        runQueue()
        device.port.delay = 150_000_000

        device.deliver(CODE)

        assertEquals("SMS:4:${NOW + 3}", late.single().first)
        assertEquals(listOf("SMS:1:$NOW"), late.single().second)
    }

    @Test
    fun `a held message whose alert nothing covers is alerted again later`() {
        val device = device(1, 50)
        device.phone.flags.refuseStore = true
        device.deliver(CODE)
        runQueue()
        assertTrue(
            device.phone.held
                .complete()
                .single()
                .alerted,
        )

        device.phone.flags.refuseStore = false
        device.deliver(CODE)
        runQueue()

        assertEquals(
            false,
            device.phone.held
                .complete()
                .single()
                .alerted,
        )
    }

    @Test
    fun `the mark of a message in the reserve file is taken back too`() {
        val phone = Phone(folder.root)
        phone.reserve.prepare()
        assertTrue(phone.reserve.put(sms(arrivedAt = NOW)))
        phone.reserve.markAlerted(phone.reserve.complete().single())

        uncover(listOf("HELD:$NOW"), phone.store, listOf(phone.held, phone.reserve))

        assertEquals(
            false,
            phone.reserve
                .complete()
                .single()
                .alerted,
        )
    }

    private fun Device.open() {
        phone.recovery(alerts).run()
        runQueue()
    }

    @Test
    fun `with the ordinary channel off, openings bring back no code that gave way`() {
        for ((kept, expected) in listOf(10 to 50, 25 to 25, 50 to 50)) {
            queue.clear()
            summaryFile.delete()
            sent = 0
            val device = device(kept, expected)
            device.phone.floor.ensure(NOW - DAY)
            device.port.blocked = LabChannel.OTHER
            repeat(kept + 8) {
                device.deliver(CODE)
                runQueue()
            }
            val showing = device.port.tags()
            val posts = device.port.posted.size
            val cancelled = device.port.cancelled.size
            assertTrue(device.listed(sent.toLong()))

            repeat(3) { device.open() }

            assertEquals("at $kept", showing, device.port.tags())
            assertEquals("no code is posted again at $kept", posts, device.port.posted.size)
            assertEquals(cancelled, device.port.cancelled.size)
        }
    }

    /** A screen that codes fill, sent a second apart, with more of them than places. */
    private fun fullOfCodes(
        kept: Int,
        expected: Int,
        blocked: Boolean,
    ): Device {
        queue.clear()
        summaryFile.delete()
        sent = 0
        val device = device(kept, expected)
        device.phone.floor.ensure(NOW - DAY)
        if (blocked) device.port.blocked = LabChannel.OTHER
        repeat(kept + 5) {
            device.phone.now = NOW + sent * 1_000L
            device.deliver(CODE)
            runQueue()
        }
        return device
    }

    /** A code saved with no alert, as after a death; its row id. */
    private fun Device.neverAlerted(arrivedAt: Long) =
        phone.store.insert(sms("$CODE never $arrivedAt", arrivedAt = arrivedAt), seen = false)

    private fun Device.row(id: Long) =
        phone.store.rows
            .first { it.id == id }

    private fun Device.threeOpenings() {
        open()
        val shown = port.tags()
        val posts = port.shown.map { it.postedAt }
        repeat(2) { open() }
        assertEquals("nothing sounds again", shown, port.tags())
        assertEquals(posts, port.shown.map { it.postedAt })
    }

    private fun eachScreen(check: (Int, Int, Boolean) -> Unit) {
        for ((kept, expected) in listOf(10 to 50, 25 to 25, 50 to 50)) {
            for (blocked in listOf(false, true)) check(kept, expected, blocked)
        }
    }

    @Test
    fun `a code found by recovery that is newer than one showing takes the oldest's place`() =
        eachScreen { kept, expected, blocked ->
            val device = fullOfCodes(kept, expected, blocked)
            val oldest = (1L..sent).first { device.listed(it) }
            val found = device.neverAlerted(NOW + (sent - 2) * 1_000L + 500)

            device.threeOpenings()

            assertTrue("at $kept, blocked $blocked", device.listed(found))
            assertTrue("at $kept the oldest gave way", !device.listed(oldest))
            assertTrue(device.row(found).seen)
            assertTrue("a code that was alerted stays seen", device.row(oldest).seen)
            if (!blocked) device.assertCovered()
        }

    @Test
    fun `a code found by recovery that is older than all showing pushes out nothing`() =
        eachScreen { kept, expected, blocked ->
            val device = fullOfCodes(kept, expected, blocked)
            val before = device.port.tags().filter { it.startsWith("SMS:") }
            val cancelled = device.port.cancelled.size
            val found = device.neverAlerted(NOW - 10_000)

            device.threeOpenings()

            assertTrue(!device.listed(found))
            assertEquals("at $kept", before, device.port.tags().filter { it.startsWith("SMS:") })
            assertEquals(cancelled, device.port.cancelled.size)
            // Counted in the summary where one can show, at the table's limit and under it.
            assertEquals("at $kept, blocked $blocked", !blocked, device.row(found).seen)
        }

    @Test
    fun `a code of the very same time as the oldest showing pushes out nothing`() {
        val device = fullOfCodes(25, 25, blocked = false)
        val oldest = (1L..sent).first { device.listed(it) }
        val cancelled = device.port.cancelled.size
        val found = device.neverAlerted(device.row(oldest).sms.arrivedAt)

        device.open()

        assertTrue(!device.listed(found) && device.listed(oldest))
        assertEquals(cancelled, device.port.cancelled.size)
    }

    @Test
    fun `with the clock set back a day a code just received still shows`() =
        eachScreen { kept, expected, blocked ->
            val device = fullOfCodes(kept, expected, blocked)
            repeat(3) {
                device.phone.now = NOW - DAY + it
                val id = device.deliver(CODE)
                runQueue()
                assertTrue("at $kept, blocked $blocked", device.listed(id))
                if (!blocked) device.assertCovered()
            }
        }

    @Test
    fun `a code only counted by recovery is logged as summarised, held or not`() {
        val device = fullOfCodes(25, 25, blocked = false)
        val row = device.neverAlerted(NOW - 10_000)
        assertTrue(device.phone.held.write(sms("$CODE held", arrivedAt = NOW - 20_000)))
        device.phone.flags.refuseStore = true

        device.open()

        val recovered =
            device.phone.log
                .read()
                .filter { it.step == LabStep.RECOVERED }
        assertEquals(Recovered.HELD_SUMMARISED, recovered.single { it.id == NOW - 20_000 }.value)
        assertEquals(Recovered.ROW_SUMMARISED, recovered.single { it.id == row }.value)
    }

    @Test
    fun `a code alerted again from recovery takes an ordinary alert's place`() {
        val device = device(10, 50)
        device.phone.floor.ensure(NOW - DAY)
        repeat(10) { device.alerts.post("m$it", "sender", "made up", LabChannel.OTHER) }
        runQueue()
        device.phone.store.insert(sms(CODE, arrivedAt = NOW), seen = false)

        device.open()

        assertTrue(device.listed(1))
        assertTrue(device.port.cancelled.all { it.startsWith("m") })
    }
}
