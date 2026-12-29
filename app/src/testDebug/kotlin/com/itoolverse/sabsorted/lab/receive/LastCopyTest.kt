// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val LONG = "made up ".repeat(375)

/** The delivery could keep nothing and showed the last copy; SMS_RECEIVED tries once more. */
class LastCopyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var phone: Phone

    @Before
    fun setUp() {
        phone = Phone(folder.root)
        phone.floor.set(NOW - DAY)
        refuseAll(true)
    }

    private fun refuseAll(on: Boolean) {
        phone.flags.refuseStore = on
        phone.flags.refuseFile = on
        phone.flags.refuseReserve = on
    }

    private fun copies() =
        phone.alerts.copies.values
            .toList()

    @Test
    fun `a second try that also fails replaces the pieces of the first`() {
        phone.deliver(sms(LONG))
        phone.announce(sms(LONG))

        assertEquals(1, copies().size)
        assertEquals(3, copies().single().size)
        assertEquals(LONG, copies().single().joinToString(""))
    }

    @Test
    fun `a second try that saves removes the copy only once its own alert is confirmed`() {
        phone.deliver(sms(LONG))
        refuseAll(false)
        val waiting = mutableListOf<() -> Unit>()
        phone.alerts.waiting = waiting

        phone.announce(sms(LONG))
        assertEquals(1, phone.store.rows.size)
        assertEquals(1, copies().size)
        waiting.forEach { it() }

        assertTrue(copies().isEmpty())
    }

    @Test
    fun `a second try that holds the message removes the copy after its alert`() {
        phone.deliver(sms(LONG))
        phone.flags.refuseFile = false

        phone.announce(sms(LONG))

        assertEquals(1, phone.held.complete().size)
        assertTrue(copies().isEmpty())
    }

    @Test
    fun `a saved message whose alert cannot show keeps the copy`() {
        phone.deliver(sms(LONG))
        refuseAll(false)
        phone.alerts.allowed = false

        phone.announce(sms(LONG))

        assertEquals(1, phone.store.rows.size)
        assertEquals(1, copies().size)
    }

    @Test
    fun `after a death in between a second set stays`() {
        phone.deliver(sms(LONG))
        phone.restart()
        phone.now += 1_000

        phone.announce(sms(LONG))

        assertEquals(2, copies().size)
    }

    @Test
    fun `two different messages keep their own sets`() {
        phone.deliver(sms("made up one"))
        phone.deliver(sms("made up two"))
        refuseAll(false)

        phone.announce(sms("made up two"))

        assertEquals(listOf(listOf("made up one")), copies())
    }

    @Test
    fun `without a sent time no copy is taken for another's`() {
        phone.deliver(sms(sentAt = 0))
        refuseAll(false)

        phone.announce(sms(sentAt = 0))

        assertEquals(1, copies().size)
    }

    @Test
    fun `a delivery never takes over an earlier copy`() {
        phone.deliver(sms())
        phone.deliver(sms())

        assertEquals(2, copies().size)
    }
}
