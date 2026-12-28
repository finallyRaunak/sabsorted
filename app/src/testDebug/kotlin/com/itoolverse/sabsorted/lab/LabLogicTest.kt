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

class LabLogicTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun outcomeOf(
        isEmulator: Boolean = true,
        command: (() -> Unit)?,
    ): List<Pair<LabStep, Long>> {
        val log = testLog(File(folder.newFolder(), "events.csv"))
        runCatching { runLabCommand(log, { isEmulator }) { command } }
        return log.read().map { it.step to it.value }
    }

    @Test
    fun `a command ends with a result or an error number`() {
        assertEquals(listOf(LabStep.RESULT to 0L), outcomeOf { })
        assertEquals(listOf(LabStep.ERROR to 1L), outcomeOf(command = null))
        assertEquals(listOf(LabStep.ERROR to 2L), outcomeOf { error("not to be logged") })
        assertEquals(listOf(LabStep.ERROR to 3L), outcomeOf { throw LabCrash() })
    }

    @Test
    fun `nothing runs off an emulator`() {
        var ran = false

        assertEquals(listOf(LabStep.ERROR to 4L), outcomeOf(isEmulator = false) { ran = true })
        assertEquals(listOf(LabStep.ERROR to 4L), outcomeOf(isEmulator = false, command = null))
        assertFalse(ran)
    }

    @Test
    fun `a failure before the command ends in an error too`() {
        val log = testLog(File(folder.root, "events.csv"))

        runLabCommand(log, { error("switching the parts on") }) { null }
        runLabCommand(log, { true }) { error("finding the command") }

        assertEquals(List(2) { LabStep.ERROR to 2L }, log.read().map { it.step to it.value })
    }

    @Test
    fun `an asked-for crash still crashes`() {
        val log = testLog(File(folder.root, "events.csv"))

        assertThrows(LabCrash::class.java) { runLabCommand(log, { true }) { { throw LabCrash() } } }
    }

    private fun record(id: Long) = LabRecord(id, 0, 1, LabArea.PROBE, LabStep.RESULT, id, 0)

    @Test
    fun `the log is paged newest first`() {
        val records = (1L..120L).map(::record)

        val first = logPage(records, page = 0, size = 50)
        val last = logPage(records, page = 9, size = 50)

        assertEquals(3, first.pageCount)
        assertEquals((120L downTo 71L).toList(), first.rows.map { it.id })
        assertEquals(2, last.page)
        assertEquals((20L downTo 1L).toList(), last.rows.map { it.id })
    }

    @Test
    fun `an empty log is one empty page`() {
        val page = logPage(emptyList(), page = 3)

        assertEquals(0, page.page)
        assertEquals(1, page.pageCount)
        assertTrue(page.rows.isEmpty())
    }

    @Test
    fun `only an emulator is one`() {
        assertTrue(isLabEmulator("ranchu"))
        assertTrue(isLabEmulator("goldfish"))
        assertFalse(isLabEmulator("qcom"))
        assertFalse(isLabEmulator(""))
    }

    @Test
    fun `made-up messages for the store are as many as asked and lie in the past`() {
        val now = 1_800_000_000_000
        val messages = seedMessages(count = 500, nowMillis = now)

        assertEquals(500, messages.size)
        assertTrue(messages.all { it.receivedAtMillis < now })
        assertEquals(500, messages.map { it.receivedAtMillis }.toSet().size)
    }
}
