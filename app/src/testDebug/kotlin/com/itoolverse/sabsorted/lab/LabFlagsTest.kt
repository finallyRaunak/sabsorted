// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LabFlagsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val kills = mutableListOf<KillKind>()

    private val log by lazy { testLog(File(folder.root, "events.csv")) }

    private fun flags() = LabFlags(folder.root, log) { kills += it }

    private fun records() = log.read()

    @Test
    fun `an unarmed point does nothing`() {
        flags().reached(KillPoint.BEFORE_SAVE)
        flags().arm(KillPoint.AFTER_SAVE, KillKind.PROCESS)
        flags().reached(KillPoint.BEFORE_SAVE)
        flags().reached(KillPoint.NONE)

        assertEquals(emptyList<KillKind>(), kills)
        assertEquals(emptyList<LabRecord>(), records())
    }

    @Test
    fun `an armed point is cleared and logged before it kills, and kills once`() {
        var seenByKiller = emptyList<LabStep>()
        val flags =
            LabFlags(folder.root, log) { kind ->
                kills += kind
                // What a process started after the kill would find.
                flags().reached(KillPoint.AFTER_SAVE)
                seenByKiller = records().map { it.step }
            }
        flags.arm(KillPoint.AFTER_SAVE, KillKind.CRASH)

        flags().reached(KillPoint.NONE)
        flags.reached(KillPoint.AFTER_SAVE)
        flags.reached(KillPoint.AFTER_SAVE)

        assertEquals(listOf(KillKind.CRASH), kills)
        assertEquals(listOf(LabStep.KILLED), seenByKiller)
        assertEquals(KillPoint.AFTER_SAVE.ordinal.toLong(), records().single().value)
    }

    @Test
    fun `arming none disarms`() {
        flags().arm(KillPoint.AFTER_ALERT, KillKind.PROCESS)
        flags().arm(KillPoint.NONE, KillKind.PROCESS)

        flags().reached(KillPoint.AFTER_ALERT)

        assertEquals(emptyList<KillKind>(), kills)
    }

    @Test
    fun `a crash is an IllegalStateException that says only lab`() {
        val flags = LabFlags(folder.root, log)
        flags.arm(KillPoint.BEFORE_ALERT, KillKind.CRASH)

        val thrown = assertThrows(IllegalStateException::class.java) { flags.reached(KillPoint.BEFORE_ALERT) }

        assertEquals("lab", thrown.message)
    }

    @Test
    fun `refusals last beyond the instance`() {
        assertFalse(flags().refuseStore || flags().refuseFile || flags().refuseReserve)

        flags().refuseStore = true
        flags().refuseReserve = true

        assertTrue(flags().refuseStore)
        assertFalse(flags().refuseFile)
        assertTrue(flags().refuseReserve)

        flags().refuseStore = false

        assertFalse(flags().refuseStore)
        assertTrue(flags().refuseReserve)
    }
}
