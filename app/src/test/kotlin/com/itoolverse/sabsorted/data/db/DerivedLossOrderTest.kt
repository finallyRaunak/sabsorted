// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class DerivedLossOrderTest {
    @get:Rule val app = KeeperFixture()

    /** What the disk holds, read past Room. */
    private fun lossNoted(): Boolean {
        val connection = BundledSQLiteDriver().open(app.userFile.path)
        return try {
            // Room may still be at the file, reading what the write changed.
            connection.execSQL("PRAGMA busy_timeout = 3000")
            connection.rows("SELECT COUNT(*) FROM db_info WHERE derived_lost_at IS NOT NULL") == listOf("1")
        } finally {
            connection.close()
        }
    }

    @Test
    fun theLossIsOnDiskBeforeAnythingOfTheOldFileIsDeleted() {
        app.fill()
        runBlocking { app.start().derived { it.dao().count() } }
        app.finishImport()
        app.derivedFile.writeText("made up ".repeat(1_000))
        val notedAtDelete = mutableListOf<Boolean>()
        val files =
            object : SafeFiles() {
                override fun delete(file: File) {
                    if (file.name.startsWith("derived.db")) notedAtDelete += lossNoted()
                    super.delete(file)
                }
            }

        assertEquals(0, runBlocking { app.start(files = files).derived { it.dao().count() } })

        assertTrue("nothing was deleted", notedAtDelete.isNotEmpty())
        assertTrue("deleted before the loss was noted", notedAtDelete.all { it })
    }
}
