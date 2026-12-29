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

class BurstTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val port = FakePort()
    private val queue = ArrayDeque<() -> Unit>()
    private val phone by lazy { Phone(folder.root) }

    private val alerts by lazy {
        CheckedAlerts(
            port,
            Words,
            SummaryList(File(folder.root, "summary")),
            background = { queue.add(it) },
            sleep = port::sleep,
            nanos = { port.nanos },
        )
    }

    private fun deliver(count: Int) =
        repeat(count) { phone.handler(alerts).handle(sms("made up note $it", sentAt = NOW - it - 1)) }

    private fun runQueue() {
        while (queue.isNotEmpty()) queue.removeFirst()()
    }

    @Test
    fun `a code behind a burst is posted without waiting and before any summary`() {
        deliver(59)
        assertEquals(0L, port.nanos)
        assertTrue(phone.store.rows.none { it.seen })

        phone.handler(alerts).handle(sms("Your OTP is 123456. Made up."))

        assertEquals(0L, port.nanos)
        assertTrue("SUMMARY" !in port.posted)
        assertEquals("SMS:60:${NOW + 59}", port.posted.last())
        assertEquals(
            listOf(60L),
            phone.store.rows
                .filter { it.seen }
                .map { it.id },
        )

        runQueue()

        assertTrue(phone.store.rows.all { it.seen })
        assertEquals(20, port.summaryCount())
        assertEquals(1, port.posted.count { it == "SUMMARY" })
        assertEquals(60, phone.steps().count { it == LabStep.ALERTED })
    }

    @Test
    fun `a process that ends before the confirmation leaves the row for recovery`() {
        deliver(1)
        queue.clear()
        phone.restart()

        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )
        phone.recovery().run()
        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
    }

    private fun recover() = phone.recovery(alerts).run()

    @Test
    fun `recovery leaves a message alone while its alert is being confirmed`() {
        port.delay = 50_000_000
        deliver(1)

        recover()

        assertEquals(1, port.posted.size)
        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )
        runQueue()
        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
        assertTrue(phone.inHand.claim(NOW))
    }

    @Test
    fun `recovery leaves a held message alone while its alert is being confirmed`() {
        phone.flags.refuseStore = true
        deliver(1)
        phone.flags.refuseStore = false

        recover()

        assertTrue(phone.store.rows.isEmpty())
        assertEquals(1, port.posted.size)
        runQueue()
        assertTrue(
            phone.held
                .complete()
                .single()
                .alerted,
        )
        recover()
        assertEquals(1, phone.store.rows.size)
    }

    @Test
    fun `the second broadcast adds nothing while the alert is being confirmed`() {
        val message = sms()
        phone.handler(alerts).handle(message)
        phone.kept.add(message)

        phone.announce(message)

        assertEquals(1, phone.store.rows.size)
        assertEquals(1, port.posted.size)
    }

    @Test
    fun `a confirmation that throws gives the message up`() {
        deliver(1)
        port.listingFails = true

        runQueue()

        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )
        assertTrue(phone.inHand.claim(NOW))
    }

    @Test
    fun `a confirmation that fails leaves the row for the next recovery`() {
        port.limit = 0
        deliver(1)
        runQueue()
        assertEquals(
            false,
            phone.store.rows
                .single()
                .seen,
        )

        port.limit = 50
        recover()

        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
        assertEquals(1, port.shown.size)
    }

    @Test
    fun `a burst that outruns the listing still ends shown or counted`() {
        port.delay = 50_000_000

        deliver(60)
        runQueue()

        assertTrue(phone.store.rows.all { it.seen })
        assertEquals(41, port.shown.size)
        assertEquals(20, port.summaryCount())
    }
}
