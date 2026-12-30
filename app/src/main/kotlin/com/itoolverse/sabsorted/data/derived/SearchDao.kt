// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category

private const val HOLDS = "m.row_id IN (SELECT rowid FROM search_index WHERE search_index MATCH ?)"

/** A message passes when it is dated in one of [times] or the index finds one of [matches] in it. */
class AnyOf(
    val times: List<LongRange>,
    val matches: List<String>,
) {
    override fun toString() = "AnyOf(content hidden)"
}

/**
 * What to look for. [match] is an index query, empty for none. [afterDateMs] and [afterRow] are those of the
 * last row read before.
 */
class HitFilter(
    val match: String,
    val anyOf: List<AnyOf> = emptyList(),
    val category: Category? = null,
    val within: LongRange? = null,
    val afterDateMs: Long = Long.MAX_VALUE,
    val afterRow: Long = Long.MAX_VALUE,
) {
    override fun toString() = "HitFilter(content hidden)"
}

@Dao
abstract class SearchDao {
    /**
     * Rows outside the recycle bin, and not drafts, which no list shows. Newest first. They are read in the order
     * of the list, each looked up in the set of row numbers the index gives, so that nothing is sorted and the
     * reading stops at [limit].
     */
    suspend fun hits(
        filter: HitFilter,
        limit: Int,
    ): List<MessageRow> {
        val where =
            mutableListOf(
                "m.placement != '${MessagePlace.BIN.name}'",
                "m.box != '${MessageBox.DRAFT.name}'",
                "(m.list_date_ms, m.row_id) < (?, ?)",
            )
        val values = mutableListOf<Any>(filter.afterDateMs, filter.afterRow)
        filter.category?.let {
            where += "m.category = ?"
            values += it.name
        }
        filter.within?.let {
            where += "m.list_date_ms BETWEEN ? AND ?"
            values.addAll(listOf(it.first, it.last))
        }
        if (filter.match.isNotEmpty()) {
            where += HOLDS
            values += filter.match
        }
        filter.anyOf.forEach { any ->
            val dated = any.times.map { "m.list_date_ms BETWEEN ? AND ?" }
            where += (dated + any.matches.map { HOLDS }).joinToString(" OR ", "(", ")")
            any.times.forEach { values.addAll(listOf(it.first, it.last)) }
            values.addAll(any.matches)
        }
        values += limit.toLong()
        val sql =
            "SELECT m.* FROM message m INDEXED BY index_message_list_date_ms " +
                "WHERE ${where.joinToString(" AND ")} ORDER BY m.list_date_ms DESC, m.row_id DESC LIMIT ?"
        return rows(
            RoomRawQuery(sql) { statement ->
                values.forEachIndexed { index, value ->
                    if (value is Long) {
                        statement.bindLong(index + 1, value)
                    } else {
                        statement.bindText(index + 1, value.toString())
                    }
                }
            },
        )
    }

    @RawQuery
    protected abstract suspend fun rows(query: RoomRawQuery): List<MessageRow>

    @Query("SELECT MIN(list_date_ms) FROM message")
    abstract suspend fun oldestListDate(): Long?

    @Query("SELECT MAX(list_date_ms) FROM message")
    abstract suspend fun newestListDate(): Long?

    @Query("DELETE FROM sync_state WHERE `key` = 'INDEX_CLEANUP_DUE'")
    abstract suspend fun cleanupDone()
}
