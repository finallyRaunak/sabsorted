// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DamageMarkerTest {
    @get:Rule val temporary = TemporaryFolder()

    private val database: File get() = temporary.root.resolve("user.db")
    private val damaged: File get() = temporary.root.resolve("damaged")

    @Test
    fun aFileOfTheSameNameAlreadyInTheFolderIsNotWrittenOver() =
        runBlocking {
            damaged.resolve("1").mkdirs()
            damaged.resolve("1/user.db").writeText("kept before")
            database.writeText("kept now")
            temporary.root.resolve("user.db.setaside").writeText("1")

            DamageMarker(database, damaged, SafeFiles()).setAside { true }

            assertEquals("kept before", damaged.resolve("1/user.db").readText())
            assertEquals("kept now", damaged.resolve("2/user.db").readText())
            assertFalse(temporary.root.resolve("user.db.setaside").exists())
        }

    @Test
    fun aMarkerThatCannotBeWrittenLeavesNoEmptyFolder() {
        database.writeText("made up")
        val full =
            object : SafeFiles() {
                override fun write(
                    file: File,
                    text: String,
                ) = throw IOException("made up")
            }

        repeat(3) {
            assertThrows(IOException::class.java) {
                runBlocking { DamageMarker(database, damaged, full).setAside { true } }
            }
        }

        assertNull(damaged.listFiles()?.firstOrNull())
    }
}
