// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.system.Os
import android.system.OsConstants
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

private const val ROWS = 2_000
private const val FILL = 100

/** The result codes of SQLite for damage. */
private const val CORRUPT = 11
private const val NOT_A_DATABASE = 26

private const val HEADER_BYTES = 100
private const val JUNK: Byte = 0x5A

@RunWith(AndroidJUnit4::class)
class SqliteDriverTest {
    @get:Rule val folder = ScratchFolder()

    private val file get() = File(folder.root, "driver.db")

    private fun <T> withDatabase(block: (SQLiteConnection) -> T): T = BundledSQLiteDriver().open(file.path).use(block)

    private fun fill() =
        withDatabase { db ->
            db.execSQL("CREATE TABLE n(id INTEGER PRIMARY KEY, v TEXT)")
            db.execSQL("BEGIN")
            db.prepare("INSERT INTO n(v) VALUES(?)").use {
                repeat(ROWS) { number ->
                    it.bindText(1, "x".repeat(FILL) + number)
                    it.step()
                    it.reset()
                }
            }
            db.execSQL("COMMIT")
        }

    private fun overwrite(
        offset: Long,
        length: Int,
    ) = RandomAccessFile(file, "rw").use {
        it.seek(offset)
        it.write(ByteArray(length) { JUNK })
    }

    /** What `quick_check` and then a read of every row report: rows, or the code of the error. */
    private fun reports(): List<String> =
        listOf("PRAGMA quick_check(1)", "SELECT SUM(LENGTH(v)) FROM n").map { sql ->
            runCatching { withDatabase { it.texts(sql).first() } }.getOrElse { error ->
                // The code alone is kept of the message.
                "error " + Regex("""Error code: (\d+)""").find(error.message.orEmpty())?.groupValues?.get(1)
            }
        }

    private fun assertReportedAndKept(
        offset: Long,
        length: Int,
        allowed: List<String>,
    ) {
        overwrite(offset, length)
        val damaged = file.readBytes()

        val reports = reports()

        assertTrue("reported $reports", reports.all { it in allowed })
        assertArrayEquals("the file is as it was left", damaged, file.readBytes())
    }

    @Test
    fun anOverwrittenHeaderIsReportedAndTheFileStays() {
        fill()

        assertReportedAndKept(0, HEADER_BYTES, listOf("error $NOT_A_DATABASE", "error $CORRUPT"))
        note("header " + reports().joinToString())
    }

    @Test
    fun anOverwrittenMiddlePageIsReportedAndTheFileStays() {
        fill()
        val page = withDatabase { it.texts("PRAGMA page_size").first().toInt() }
        val middle = file.length() / page / 2 * page

        overwrite(middle, page)
        val damaged = file.readBytes()
        val (check, read) = reports()

        // quick_check may answer with a line that describes the damage, instead of an error.
        assertTrue("quick_check said ok", check != "ok")
        assertEquals("error $CORRUPT", read)
        assertArrayEquals("the file is as it was left", damaged, file.readBytes())
        note("middle_page quick_check_is_error=${if (check.startsWith("error")) 1 else 0}")
    }

    @Test
    fun quickCheckOfAWholeDatabaseSaysOk() {
        fill()

        assertEquals(listOf("ok"), withDatabase { it.texts("PRAGMA quick_check") })
    }

    @Test
    fun theSimpleTokenizerKeepsHindiVowelMarksInTheWord() =
        withDatabase { db ->
            db.execSQL("CREATE VIRTUAL TABLE words USING fts4(body, tokenize=simple)")
            db.execSQL("INSERT INTO words VALUES('किताब खाता है।')")
            db.execSQL("CREATE VIRTUAL TABLE terms USING fts4aux(words)")

            fun matches(word: String) = db.texts("SELECT COUNT(*) FROM words WHERE words MATCH '$word'").first()

            // The full stop of Devanagari stays on its word: the app has to take it off itself.
            assertEquals(listOf("किताब", "खाता", "है।"), db.texts("SELECT term FROM terms WHERE col = '*'"))
            assertEquals("1", matches("किताब"))
            assertEquals("1", matches("कि*"))
            // The letters between two vowel marks are not a word of their own.
            assertEquals("0", matches("ताब"))
            assertEquals("0", matches("ब"))
        }

    @Test
    fun theSettingsAndPageSizesAreNoted() =
        withDatabase { db ->
            fun setting(name: String) = db.texts("PRAGMA $name").first()

            note(
                "database_page_size=${setting("page_size")} device_page_size=${Os.sysconf(OsConstants._SC_PAGESIZE)}" +
                    " default_secure_delete=${setting("secure_delete")}" +
                    " default_synchronous=${setting("synchronous")}" +
                    " sqlite=${db.texts("SELECT sqlite_version()").first()}",
            )
        }
}
