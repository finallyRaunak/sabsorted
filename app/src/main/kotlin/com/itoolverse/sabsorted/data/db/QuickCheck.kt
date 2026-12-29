// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What `PRAGMA quick_check` says about a file, and when that is proof of damage (DATA-39).

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection

/** SQLite writes a code into a row in these two forms. */
private val ROW_CODE = Regex("""error code[= ](\d+)""")

/** A page of an overflow or free-list chain that could not be fetched. */
private const val UNFETCHED = "failed to get page"

private enum class Answer { SOUND, DAMAGED, SUSPECT, UNCLEAR }

/** Nothing certain was said about the file. */
internal class NotProven : Exception("quick_check proved nothing")

/**
 * True when the database [connect] opens is proven damaged, false when it is sound. Throws [NotProven] when
 * it is neither: the file stays, and the check has not been done.
 *
 * `quick_check` reports a page it cannot read as a row of its answer, not as an error. In SQLite 3.50.1, the
 * version bundled here (https://sqlite.org/src/file?name=src/btree.c&ci=version-3.50.1):
 * - `checkTreePage` writes "unable to get the page. error code=N" whatever made the read fail, and
 *   "btreeInitPage() returns error code N" for a page that does not parse. Such a row is judged by its code,
 *   and any code but those of damage wins.
 * - `checkList` writes "failed to get page N", without a code, only when the pager cannot fetch a page of an
 *   overflow or free-list chain. `checkRef` has already refused page 0 and pages past the end, and the pager
 *   does not judge content, so this is a failed read or memory. It makes the whole answer prove nothing, as
 *   the pages behind it then show as "never used". Damaged chains show in other words.
 *
 * Other text without a code has to be said again, word for word, by a second check on a new connection.
 * Running out of memory is raised as an error.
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
        rows.any { UNFETCHED in it } -> Answer.UNCLEAR
        codes.any { it == null || !isDamageCode(it) } -> Answer.UNCLEAR
        codes.isNotEmpty() -> Answer.DAMAGED
        rows.isEmpty() || rows.any { it.isBlank() } -> Answer.UNCLEAR
        else -> Answer.SUSPECT
    }
}
