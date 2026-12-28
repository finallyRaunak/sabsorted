// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.LabCrash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecoveryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var phone: Phone

    @Before
    fun setUp() {
        phone = Phone(folder.root)
        phone.floor.set(NOW - 3 * DAY)
    }

    private fun row(
        arrivedAt: Long,
        body: String = "made up $arrivedAt",
    ) = phone.store.insert(sms(body, sentAt = 0, arrivedAt = arrivedAt), seen = false)

    private fun seen() = phone.store.rows.count { it.seen }

    @Test
    fun `rows from before the floor or the last day are marked seen without an alert`() {
        phone.floor.set(NOW - 1_000)
        row(NOW - 2_000)
        row(NOW - 2 * DAY)
        row(NOW - 500)

        phone.recovery().run()

        assertEquals(1, phone.alerts.posts.size)
        assertEquals(3, seen())
    }

    @Test
    fun `a missing floor starts the 24-hour window, and one in the future is brought back`() {
        val fresh = Phone(folder.newFolder())
        fresh.recovery().run()
        assertEquals(NOW - DAY, fresh.floor.get())

        fresh.floor.set(NOW + DAY)
        fresh.recovery().run()
        assertEquals(NOW, fresh.floor.get())
    }

    @Test
    fun `a row saved just before a death, with no floor yet written, still alerts`() {
        val fresh = Phone(folder.newFolder())
        fresh.store.insert(sms("OTP 4321 made up", sentAt = 0, arrivedAt = NOW - 500), seen = false)

        fresh.recovery().run()

        assertEquals(1, fresh.alerts.posts.size)
    }

    private val twin = sms("made up twin", arrivedAt = NOW - 100)

    /** Both files are tried once, with the store refusing. */
    private fun twoTriedFiles() {
        assertTrue(phone.held.write(twin))
        assertTrue(phone.held.write(twin))
        phone.store.refusal = { 0 }
        phone.recovery().run()
        phone.store.refusal = null
    }

    @Test
    fun `two held files that are alike become two rows`() {
        twoTriedFiles()

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
        assertTrue(phone.held.complete().isEmpty())
    }

    @Test
    fun `one row that is already there answers for one of two held files only`() {
        twoTriedFiles()
        phone.store.insert(twin, seen = false)

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
        assertTrue(phone.held.complete().isEmpty())
    }

    @Test
    fun `one row answers for one file across the held directory and the reserve`() {
        phone.reserve.prepare()
        assertTrue(phone.held.write(twin))
        assertTrue(phone.reserve.put(twin))
        phone.store.refusal = { 0 }
        phone.recovery().run()
        phone.store.refusal = null

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `a death between two held files that are alike loses neither`() {
        twoTriedFiles()
        var inserts = 0
        phone.store.refusal = { if (inserts++ == 0) null else throw LabCrash() }
        assertThrows(LabCrash::class.java) { phone.recovery().run() }
        phone.store.refusal = null
        phone.restart()

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
        assertTrue(phone.held.complete().isEmpty())
    }

    private fun gain(on: Phone) = roleGained(on.floor, on.store, on.held, on.reserve, NOW)

    @Test
    fun `a first gain with nothing saved sets the floor, and a regain leaves it`() {
        val fresh = Phone(folder.newFolder())
        gain(fresh)
        assertEquals(NOW, fresh.floor.get())

        gain(phone)
        assertEquals(NOW - 3 * DAY, phone.floor.get())
    }

    @Test
    fun `a gain sets no floor once something is saved, or when that cannot be told`() {
        val withRow = Phone(folder.newFolder())
        withRow.store.insert(sms(arrivedAt = NOW - 10), seen = false)
        val withFile = Phone(folder.newFolder())
        assertTrue(withFile.held.write(sms(arrivedAt = NOW - 10)))
        val unreadable = Phone(folder.newFolder())
        unreadable.store.lookUpFails = true

        listOf(withRow, withFile, unreadable).forEach {
            gain(it)
            assertNull(it.floor.get())
        }
    }

    @Test
    fun `a code pending over a loss and regain of the role alerts, the other app's rows stay silent`() {
        row(NOW - 2_000, "OTP 4321 made up")
        phone.roleHeld = false
        phone.recovery().run()
        row(NOW - 1_000)
        phone.store.rows
            .last()
            .anothers = true
        phone.roleHeld = true

        gain(phone)
        phone.recovery().run()

        assertEquals(listOf(LabChannel.CODES), phone.alerts.posts.map { it.channel })
        assertEquals(2, seen())
    }

    @Test
    fun `a floor that cannot be written skips no missed alert`() {
        val blocked = folder.root.resolve("blocked").apply { writeText("a file, so no floor under it") }
        val floor = AlertFloor(blocked.resolve("alert_floor"))
        assertEquals(NOW - DAY, floor.ensure(NOW))
        row(NOW - 500)

        Recovery(
            phone.store,
            phone.held,
            phone.reserve,
            phone.alerts,
            phone.flags,
            phone.log,
            { NOW },
            floor,
            InHand(),
        ) { true }.run()

        assertEquals(1, phone.alerts.posts.size)
    }

    @Test
    fun `the alerts command marks seen only what is showing, the code last`() {
        phone.alerts.allowed = false
        postMany(3, phone.store, phone.alerts, phone.inHand, ArrivalTimes(), phone.log) { NOW }
        assertEquals(0, seen())

        phone.alerts.allowed = true
        postMany(3, phone.store, phone.alerts, phone.inHand, ArrivalTimes(), phone.log) { NOW + 10 }

        assertEquals(3, seen())
        assertEquals(
            listOf(LabChannel.OTHER, LabChannel.OTHER, LabChannel.CODES),
            phone.alerts.posts.map { it.channel },
        )
    }

    @Test
    fun `more than five give one summary, and every code its own alert`() {
        repeat(6) { row(NOW - it) }
        row(NOW - 100, "OTP 4321 made up")

        phone.recovery().run()

        assertEquals(listOf(LabChannel.CODES), phone.alerts.posts.map { it.channel })
        assertEquals(listOf(6), phone.alerts.summaries)
        assertEquals(7, seen())
    }

    @Test
    fun `rows this process is handling are left alone`() {
        row(NOW - 10)
        phone.inHand.claim(NOW - 10)

        phone.recovery().run()

        assertTrue(phone.alerts.posts.isEmpty())
        assertEquals(0, seen())
    }

    @Test
    fun `without the role nothing is inserted and no row is touched, a held message still alerts`() {
        row(NOW - 10)
        phone.held.write(sms(arrivedAt = NOW - 20))
        phone.roleHeld = false

        phone.recovery().run()

        assertEquals(1, phone.alerts.posts.size)
        assertEquals(1, phone.store.rows.size)
        assertEquals(0, seen())
        assertTrue(
            phone.held
                .complete()
                .single()
                .alerted,
        )
    }

    @Test
    fun `a tried file whose row is there is not inserted again`() {
        val message = sms(arrivedAt = NOW - 10)
        phone.held.write(message)
        phone.held.markTried(phone.held.complete().single())
        // Inserted, then the process died before the file was deleted and before any alert.
        phone.store.insert(message, seen = false)

        phone.recovery().run()

        assertEquals(1, phone.store.rows.size)
        assertTrue(phone.held.complete().isEmpty())
        assertEquals(1, phone.alerts.posts.size)
        assertEquals(1, seen())
    }

    @Test
    fun `a file not marked as tried is inserted even beside a row that looks the same`() {
        val message = sms(arrivedAt = NOW - 10)
        phone.store.insert(message, seen = true)
        phone.held.write(message)

        phone.recovery().run()

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `a refused retry keeps the file, marked as tried`() {
        phone.held.write(sms(arrivedAt = NOW - 10))
        phone.store.refusal = { 0 }

        phone.recovery().run()
        phone.recovery().run()

        assertTrue(
            phone.held
                .complete()
                .single()
                .tried,
        )
        assertEquals(1, phone.alerts.posts.size)
    }
}
