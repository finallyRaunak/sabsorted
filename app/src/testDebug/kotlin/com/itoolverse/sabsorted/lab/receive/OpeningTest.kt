// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Alerts that let something happen just before the first one is posted, as another thread could. */
private class Interrupted(
    private val alerts: LabAlerts,
    private var meanwhile: (() -> Unit)?,
) : LabAlerts by alerts {
    override fun post(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
    ): Boolean {
        meanwhile?.also { meanwhile = null }?.invoke()
        return alerts.post(tag, sender, text, channel)
    }

    // Not delegated: the interface's own way goes through the post above.
    override fun postLater(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
        settled: (Boolean) -> Unit,
    ) = settled(post(tag, sender, text, channel))
}

class OpeningTest {
    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var phone: Phone
    private val opening = OpeningRecovery()

    @Before
    fun setUp() {
        phone = Phone(folder.root)
        phone.floor.set(NOW - DAY)
    }

    private fun open() = opening.run { phone.recovery().run() }

    @Test
    fun `a second opening in the same process stores a held message`() {
        phone.store.refusal = { 0 }
        phone.deliver(sms())
        open()
        assertEquals(0, phone.store.rows.size)

        phone.store.refusal = null
        open()

        assertEquals(1, phone.store.rows.size)
        assertEquals(0, phone.held.complete().size)
        assertEquals(1, phone.alerts.shownTags.size)
        assertEquals(1, phone.alerts.posts.size)
    }

    @Test
    fun `opening during a delivery neither doubles nor alerts twice`() {
        phone.handler(Interrupted(phone.alerts) { open() }).handle(sms())
        open()

        assertEquals(1, phone.store.rows.size)
        assertEquals(1, phone.alerts.posts.size)
    }

    @Test
    fun `opening during a refused delivery neither doubles nor alerts twice`() {
        phone.store.refusal = { 0 }
        phone.handler(Interrupted(phone.alerts) { open() }).handle(sms())
        phone.store.refusal = null
        open()

        assertEquals(1, phone.store.rows.size)
        assertEquals(1, phone.alerts.posts.size)
    }

    @Test
    fun `a second call during a run is dropped, and the next one runs`() {
        var runs = 0
        opening.run {
            runs++
            opening.run { runs++ }
        }
        assertEquals(1, runs)

        opening.run { runs++ }
        assertEquals(2, runs)
    }

    @Test
    fun `a run that failed does not stop the next`() {
        runCatching { opening.run { error("made up") } }
        var ran = false

        opening.run { ran = true }

        assertEquals(true, ran)
    }
}
