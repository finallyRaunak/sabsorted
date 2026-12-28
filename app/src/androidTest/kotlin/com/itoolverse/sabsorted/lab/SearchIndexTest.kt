// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.os.SystemClock
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.itoolverse.sabsorted.lab.storage.countBytes
import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val ROWS = 50_000

/** Every so many rows holds the word that is removed later. */
private const val EVERY = 500

private const val MARKED = "qzxwvjkremovedmarker"

/**
 * What is looked for in bytes. The index stores a word as what differs from the word before it, so
 * the first letters may be left out.
 */
private const val SOUGHT = "wvjkremovedmarker"

/**
 * Whether a removed word leaves the search file. The index is as the data model has it for
 * `derived.db`: FTS4 with the `simple` tokenizer, write-ahead log.
 */
@RunWith(AndroidJUnit4::class)
class SearchIndexTest {
    @get:Rule val folder = ScratchFolder()

    private val file get() = File(folder.root, "search.db")
    private val log get() = File(file.path + "-wal")

    /** How often the word is in the file's bytes. 0 for a file that is not there. */
    private fun count(from: File): Int {
        if (!from.exists()) return 0
        return from.inputStream().use { countBytes(it, SOUGHT.toByteArray()) }
    }

    /** How many stored pieces of the index itself hold the word. The content table is not looked at. */
    private fun SQLiteConnection.indexPieces(): Int {
        val word = "CAST('$SOUGHT' AS BLOB)"
        return texts(
            "SELECT (SELECT COUNT(*) FROM search_index_segments WHERE instr(block, $word) > 0)" +
                " + (SELECT COUNT(*) FROM search_index_segdir WHERE instr(root, $word) > 0)",
        ).first().toInt()
    }

    private fun SQLiteConnection.noteCounts(
        secureDelete: Int,
        state: String,
    ) {
        note(
            "search secure_delete=$secureDelete $state database=${count(file)} log=${count(log)}" +
                " index_pieces=${indexPieces()}",
        )
    }

    private fun SQLiteConnection.fill() {
        execSQL("BEGIN")
        prepare("INSERT INTO search_index(rowid, body, sender, extra) VALUES(?, ?, ?, '')").use {
            for (row in 1..ROWS) {
                val message = PracticeSet.all[row % PracticeSet.all.size].sms
                it.bindLong(1, row.toLong())
                val mark = if (row % EVERY == 0) " $MARKED" else ""
                it.bindText(2, message.body.lowercase() + " " + row + mark)
                it.bindText(3, message.sender)
                it.step()
                it.reset()
            }
        }
        execSQL("COMMIT")
    }

    /** The data model's steps: rows removed with their words, then `optimize`. Then [after]. */
    private fun removeAndOptimize(
        secureDelete: Int,
        after: SQLiteConnection.() -> Unit,
    ) {
        BundledSQLiteDriver().open(file.path).use { db ->
            assertEquals(listOf("wal"), db.texts("PRAGMA journal_mode=WAL"))
            db.execSQL("PRAGMA secure_delete=$secureDelete")
            db.execSQL("CREATE VIRTUAL TABLE search_index USING fts4(body, sender, extra, tokenize=simple)")
            db.fill()
            // A missing file counts as 0, so the search has to be seen finding the word on disk.
            assertTrue("the database file is there", file.exists())
            assertTrue("the word is in the files' bytes", count(file) + count(log) > 0)
            // Two controls, without which a count of 0 later could mean that nothing was ever found:
            // the index knows the word, and the bytes looked for are in what the index stores.
            db.execSQL("CREATE VIRTUAL TABLE terms USING fts4aux(search_index)")
            val rows = db.texts("SELECT documents FROM terms WHERE term = '$MARKED' AND col = '*'")
            assertEquals(listOf("${ROWS / EVERY}"), rows)
            assertTrue("the word is in the index's own bytes", db.indexPieces() > 0)

            db.execSQL("DELETE FROM search_index WHERE rowid % $EVERY = 0")
            db.noteCounts(secureDelete, "before_optimize")

            val started = SystemClock.elapsedRealtime()
            db.execSQL("INSERT INTO search_index(search_index) VALUES('optimize')")
            note("search secure_delete=$secureDelete optimize_millis=${SystemClock.elapsedRealtime() - started}")
            db.noteCounts(secureDelete, "after_optimize")

            val matching = "SELECT COUNT(*) FROM search_index WHERE search_index MATCH '$MARKED'"
            assertEquals(listOf("0"), db.texts(matching))
            db.after()
        }
    }

    /** Records only: the write-ahead log may still hold the word. */
    @Test
    fun recordsWhatDeleteAndOptimizeLeaveWithSecureDelete() {
        removeAndOptimize(secureDelete = 1) {}
    }

    /** For comparison. Records only. */
    @Test
    fun recordsWhatDeleteAndOptimizeLeaveWithoutSecureDelete() {
        removeAndOptimize(secureDelete = 0) {}
    }

    /** One step more than the data model has. */
    @Test
    fun afterATruncatingCheckpointNeitherFileHoldsARemovedWord() {
        removeAndOptimize(secureDelete = 1) {
            // The first column is 1 when a reader or writer kept the checkpoint from finishing.
            assertEquals("busy", listOf("0"), texts("PRAGMA wal_checkpoint(TRUNCATE)"))
            noteCounts(1, "after_checkpoint")
            assertEquals("pieces of the index", 0, indexPieces())
            assertEquals("database file", 0, count(file))
            assertEquals("write-ahead log", 0, count(log))
        }
    }
}
