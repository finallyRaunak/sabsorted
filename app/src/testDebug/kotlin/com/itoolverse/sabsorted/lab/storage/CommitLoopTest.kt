// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CommitLoopTest {
    @get:Rule val folder = TemporaryFolder()

    private val steps = mutableListOf<String>()

    private val target =
        object : CommitTarget {
            var failAt = 0L

            override fun commit(number: Long) {
                if (number == failAt) throw IOException("made up")
                steps += "commit $number"
            }

            override fun close() = Unit
        }

    @Test
    fun `each number is acknowledged only after its commit returned`() {
        val last = commitNumbers(target, { steps += "ack $it" }, maxCommits = 3) { true }

        assertEquals(3, last)
        assertEquals(listOf("commit 1", "ack 1", "commit 2", "ack 2", "commit 3", "ack 3"), steps)
    }

    @Test
    fun `a commit that failed is not acknowledged`() {
        target.failAt = 2

        assertThrows(IOException::class.java) {
            commitNumbers(target, { steps += "ack $it" }, maxCommits = 9) { true }
        }

        assertEquals(listOf("commit 1", "ack 1"), steps)
    }

    @Test
    fun `it stops when told to`() {
        var left = 2

        assertEquals(2, commitNumbers(target, {}, maxCommits = 9) { left-- > 0 })
    }

    private fun replace(syncDirectory: Boolean): List<String> {
        val file = File(folder.root, "number")
        replaceFile(
            file,
            "7",
            syncDirectory,
            object : FileSteps {
                override fun flush(out: java.io.FileOutputStream) {
                    steps += "flush, target there: ${file.exists()}"
                }

                override fun syncDirectory(directory: File) {
                    steps += "directory, target holds: ${file.readText()}"
                }
            },
        )
        assertEquals("7", file.readText())
        assertArrayEquals(arrayOf("number"), folder.root.list())
        return steps
    }

    @Test
    fun `a file is flushed before the rename and its directory after it`() {
        assertEquals(listOf("flush, target there: false", "directory, target holds: 7"), replace(true))
    }

    @Test
    fun `the third mode leaves the directory out`() {
        assertEquals(listOf("flush, target there: false"), replace(false))
    }

    @Test
    fun `a whole file of one number is read back`() {
        val file = folder.newFile()
        file.writeText("41\n")

        assertEquals(CheckResult(41, VERDICT_OK), checkFile(file))
    }

    @Test
    fun `an empty, torn or missing file is told apart`() {
        val file = folder.newFile()

        assertEquals(CheckResult(NONE_FOUND, VERDICT_NOT_OK), checkFile(file))
        file.writeText("41")
        assertEquals(CheckResult(NONE_FOUND, VERDICT_NOT_OK), checkFile(file))
        file.delete()
        assertEquals(CheckResult(NONE_FOUND, VERDICT_MISSING), checkFile(file))
    }

    @Test
    fun `the error code of SQLite is kept, never its text`() {
        assertEquals(-11, sqliteVerdict(RuntimeException("Error code: 11, message: database disk image is malformed")))
        // An error without a code is not reported as SQLite's error 1.
        assertEquals(VERDICT_UNKNOWN_ERROR, sqliteVerdict(RuntimeException("something else")))
    }

    @Test
    fun `a connection with the journal asked for says so with its synchronous setting`() {
        assertEquals(12, openedValue(CommitMode.FULL, "truncate", 2))
        assertEquals(10, openedValue(CommitMode.OFF, "truncate", 0))
    }

    @Test
    fun `a connection with other settings than the mode asks for is refused`() {
        assertThrows(IllegalStateException::class.java) { openedValue(CommitMode.FULL, "wal", 2) }
        assertThrows(IllegalStateException::class.java) { openedValue(CommitMode.OFF, "delete", 0) }
        assertThrows(IllegalStateException::class.java) { openedValue(CommitMode.FULL, "truncate", 1) }
        assertThrows(IllegalStateException::class.java) { openedValue(CommitMode.OFF, "truncate", 2) }
    }
}
