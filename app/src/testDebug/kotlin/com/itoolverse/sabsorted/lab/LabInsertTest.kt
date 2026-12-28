// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Android answers a refused insert with a URI ending in 0, such as `content://sms/inbox/0`, not
 * with null. `android.net.Uri` cannot be built on the JVM, so its last segment stands for it.
 */
class LabInsertTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `only a row with a number above zero was written`() {
        assertEquals(57L, rowId("57")) // content://sms/57
        assertEquals(0L, rowId("0")) // content://sms/inbox/0
        assertEquals(0L, rowId("inbox")) // content://sms/inbox
        assertEquals(0L, rowId("-1"))
        assertEquals(0L, rowId(null))
    }

    @Test
    fun `no URI is no row`() {
        assertEquals(0L, insertedId(null))
        assertEquals(0L, insertRow { null })
    }

    @Test
    fun `an insert that throws is refused`() {
        assertEquals(0L, insertRow { throw SecurityException("not to be passed on") })
    }

    @Test
    fun `a full seeding logs its count`() {
        assertEquals(listOf(Triple(LabStep.RESULT, 0L, 50L)), seedingLog(asked = 50, added = 50))
    }

    @Test
    fun `a short seeding also logs how many are missing`() {
        assertEquals(
            listOf(Triple(LabStep.RESULT, 0L, 48L), Triple(LabStep.ERROR, 50L, 2L)),
            seedingLog(asked = 50, added = 48),
        )
    }

    private fun seedingLog(
        asked: Int,
        added: Int,
    ): List<Triple<LabStep, Long, Long>> {
        val log = testLog(File(folder.root, "events.csv"))
        logSeeded(log, asked, added)
        return log.read().map { Triple(it.step, it.id, it.value) }
    }
}
