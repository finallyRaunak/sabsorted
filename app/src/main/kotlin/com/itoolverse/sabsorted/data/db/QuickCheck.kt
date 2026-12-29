// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What `PRAGMA quick_check` says about a file, and when that is proof of damage (DATA-39).

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection

/** SQLite writes a code into a row in these two forms. */
private val ROW_CODE = Regex("""error code[= ](\d+)""")

private enum class Answer { SOUND, DAMAGED, SUSPECT, UNCLEAR }

/** Nothing certain was said about the file. */
internal class NotProven : Exception("quick_check proved nothing")

/**
 * True when the database [connect] opens is proven damaged, false when it is sound. Throws [NotProven] when
 * it is neither: the file stays, and the check has not been done.
 *
 * `quick_check` reports a page it cannot read as a row of its answer, not as an error. In SQLite 3.50.1, the
 * version bundled here, `checkTreePage` in `btree.c` writes "unable to get the page. error code=N" whatever
 * made the read fail, and "btreeInitPage() returns error code N" for a page that does not parse; `checkList`
 * writes "failed to get page N", without a code, for an overflow or free-list page it cannot read
 * (https://sqlite.org/src/file?name=src/btree.c&ci=version-3.50.1). Only running out of memory is raised as
 * an error. So a row with a code is judged by the code, where any code but those of damage wins, and other
 * text has to be said again, word for word, by a second check on a new connection.
 */
internal fun quickCheckProvesDamage(connect: () -> SQLiteConnection): Boolean {
    fun ask() = connect().use { it.rows("PRAGMA quick_check") }
    val first = ask()
    return when (judge(first)) {
        Answer.SOUND -> {
            false
        }

        Answer.DAMAGED -> {
            true
        }

        Answer.UNCLEAR -> {
            throw NotProven()
        }

        Answer.SUSPECT -> {
            val second = ask()
            val again = judge(second)
            if (again != Answer.SOUND && again != Answer.DAMAGED && second != first) throw NotProven()
            again != Answer.SOUND
        }
    }
}

private fun judge(rows: List<String>): Answer {
    val codes = rows.flatMap { row -> ROW_CODE.findAll(row).map { it.groupValues[1].toIntOrNull() } }
    return when {
        rows == listOf("ok") -> Answer.SOUND
        codes.any { it == null || !isDamageCode(it) } -> Answer.UNCLEAR
        codes.isNotEmpty() -> Answer.DAMAGED
        rows.isEmpty() || rows.any { it.isBlank() } -> Answer.UNCLEAR
        else -> Answer.SUSPECT
    }
}
