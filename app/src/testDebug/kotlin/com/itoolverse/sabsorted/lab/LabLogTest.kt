// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A log whose clock and process id are made up, since the device's own do not exist on the JVM. */
internal fun testLog(file: File): LabLog {
    var nanos = 0L
    return LabLog(file, elapsedNanos = { ++nanos }, pid = { 1 })
}

class LabLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "lab/events.csv") }

    @Test
    fun `a record comes back as written`() {
        val log = testLog(file)

        log.add(LabArea.RECEIVE, LabStep.SAVED, id = 7, value = -2)
        log.add(LabArea.MMS, LabStep.RESULT)

        val records = testLog(file).read()
        assertEquals(listOf(LabStep.SAVED, LabStep.RESULT), records.map { it.step })
        val first = records.first()
        assertEquals(LabArea.RECEIVE, first.area)
        assertEquals(7L, first.id)
        assertEquals(-2L, first.value)
        assertTrue(first.elapsedNanos <= records.last().elapsedNanos)
    }

    @Test
    fun `no file means no records`() {
        assertEquals(emptyList<LabRecord>(), testLog(file).read())
    }

    @Test
    fun `a torn last line is skipped and does not spoil the next one`() {
        val log = testLog(file)
        log.add(LabArea.SEND, LabStep.SAVED, id = 1)
        // Cut inside the value, where what is left still looks like a number.
        file.appendText("5,6,7,SEND,SAVED,2,12")

        assertEquals(listOf(1L), log.read().map { it.id })

        log.add(LabArea.SEND, LabStep.SAVED, id = 3)

        assertEquals(listOf(1L, 3L), log.read().map { it.id })
    }

    @Test
    fun `a line that is not a record is skipped`() {
        val log = testLog(file)
        log.add(LabArea.SEND, LabStep.SAVED, id = 1)
        file.appendText("x,y\n1,2,3,NOWHERE,SAVED,4,5;\n")

        assertEquals(listOf(1L), log.read().map { it.id })
    }

    @Test
    fun `clear empties the log`() {
        val log = testLog(file)
        log.add(LabArea.SEND, LabStep.SAVED)

        log.clear()

        assertEquals(emptyList<LabRecord>(), log.read())
    }

    @Test
    fun `no text can be logged`() {
        val adds = LabLog::class.java.declaredMethods.filter { it.name.startsWith("add") }
        val types = adds.flatMap { it.parameterTypes.toList() }

        assertTrue(types.isNotEmpty())
        assertFalse(types.any { CharSequence::class.java.isAssignableFrom(it) || it == CharArray::class.java })
    }
}
