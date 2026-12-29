// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import com.itoolverse.sabsorted.lab.KillKind
import com.itoolverse.sabsorted.lab.KillPoint
import com.itoolverse.sabsorted.lab.LabCrash
import com.itoolverse.sabsorted.lab.LabStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecondChanceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var phone: Phone

    @Before
    fun setUp() {
        phone = Phone(folder.root)
        phone.reserve.prepare()
        phone.floor.set(NOW - DAY)
    }

    private fun killDelivery(
        point: KillPoint,
        message: IncomingSms = sms(),
    ) {
        phone.flags.arm(point, KillKind.PROCESS)
        assertThrows(LabCrash::class.java) { phone.deliver(message) }
        phone.restart()
    }

    private fun held() = phone.held.complete() + phone.reserve.complete()

    private fun assertOneRowOneAlert() {
        assertEquals(1, phone.store.rows.size)
        assertEquals(1, phone.alerts.shownTags.size)
        assertTrue(
            phone.store.rows
                .single()
                .seen,
        )
    }

    @Test
    fun `killed before the save, the second broadcast saves and alerts`() {
        killDelivery(KillPoint.BEFORE_SAVE)

        phone.announce(sms())

        assertOneRowOneAlert()
        assertTrue(LabStep.SAVED_LATE in phone.steps())
    }

    @Test
    fun `killed during a refusal, the second broadcast holds it`() {
        phone.flags.refuseStore = true
        killDelivery(KillPoint.DURING_REFUSAL)

        phone.announce(sms())

        assertEquals(1, held().size)
        assertEquals(1, phone.alerts.shownTags.size)
    }

    @Test
    fun `a normal delivery then the second broadcast gives one row`() {
        phone.deliver(sms())
        phone.announce(sms())

        assertOneRowOneAlert()
        assertTrue(LabStep.SAVED_LATE !in phone.steps())
    }

    @Test
    fun `a saved message is found by a new process`() {
        killDelivery(KillPoint.AFTER_SAVE)

        phone.announce(sms())
        phone.recovery().run()

        assertOneRowOneAlert()
    }

    @Test
    fun `a look-up that fails gives a second row, not a loss`() {
        killDelivery(KillPoint.AFTER_SAVE)
        phone.store.lookUpFails = true

        phone.announce(sms())

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `a held message is not doubled`() {
        listOf(false, true).forEach { fileRefused ->
            phone = Phone(folder.newFolder())
            phone.reserve.prepare()
            phone.flags.refuseStore = true
            phone.flags.refuseFile = fileRefused
            killDelivery(KillPoint.AFTER_SAVE)
            phone.flags.refuseStore = false

            phone.announce(sms())

            assertTrue(phone.store.rows.isEmpty())
            assertEquals(1, held().size)
        }
    }

    @Test
    fun `a delivery that kept nothing is tried again`() {
        phone.flags.refuseStore = true
        phone.flags.refuseFile = true
        phone.flags.refuseReserve = true
        phone.deliver(sms())
        phone.flags.refuseStore = false

        phone.announce(sms())

        assertEquals(1, phone.store.rows.size)
    }

    @Test
    fun `of two different messages the killed one is saved`() {
        phone.deliver(sms("first", sentAt = NOW - 9_000))
        killDelivery(KillPoint.BEFORE_SAVE, sms("first", sentAt = NOW - 8_000))

        phone.announce(sms("first", sentAt = NOW - 8_000))

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `an equal message from long ago does not hide a new one`() {
        phone.deliver(sms())
        phone.restart()
        phone.now += 11 * 60_000

        phone.announce(sms())

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `without a sent time nothing is taken as already there`() {
        phone.deliver(sms(sentAt = 0))
        killDelivery(KillPoint.BEFORE_SAVE, sms(sentAt = 0))

        phone.announce(sms(sentAt = 0))

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `without a sent time two normal deliveries still give two rows`() {
        repeat(2) { phone.deliver(sms(sentAt = 0)) }
        repeat(2) { phone.announce(sms(sentAt = 0)) }

        assertEquals(2, phone.store.rows.size)
    }

    @Test
    fun `without the role the second broadcast does nothing`() {
        phone.roleHeld = false

        phone.announce(sms())

        assertTrue(phone.store.rows.isEmpty() && held().isEmpty() && phone.alerts.posts.isEmpty())
    }

    @Test
    fun `a second kill during the second broadcast loses it, and is logged`() {
        killDelivery(KillPoint.BEFORE_SAVE)
        phone.secondFlags.arm(KillPoint.BEFORE_SAVE, KillKind.PROCESS)

        assertThrows(LabCrash::class.java) { phone.announce(sms()) }

        assertTrue(phone.store.rows.isEmpty())
        assertEquals(2, phone.steps().count { it == LabStep.KILLED })
    }
}
