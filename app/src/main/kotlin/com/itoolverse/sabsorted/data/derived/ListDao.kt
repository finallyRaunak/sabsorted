// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Query
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind

/** What tells whether a row is of a message of the store, without the rest of the row. */
@Suppress("LongParameterList") // One value for each column compared.
class RowKey(
    @ColumnInfo(name = "row_id") val rowId: Long,
    val kind: MessageKind,
    @ColumnInfo(name = "provider_id") val providerId: Long,
    @ColumnInfo(name = "date_ms") val dateMs: Long,
    val box: MessageBox,
    @ColumnInfo(name = "thread_id") val threadId: Long?,
    @ColumnInfo(name = "party_mark") val partyMark: Long?,
    @ColumnInfo(name = "is_read") val isRead: Boolean,
)

/** What the lists ask of the index besides the rows at the ids the store gives. */
@Dao
interface ListDao {
    /** The keys of all rows, a page after [afterRow], which starts at 0. */
    @Query(
        "SELECT row_id, kind, provider_id, date_ms, box, thread_id, party_mark, is_read FROM message " +
            "WHERE row_id > :afterRow ORDER BY row_id LIMIT :limit",
    )
    suspend fun rowKeys(
        afterRow: Long,
        limit: Int,
    ): List<RowKey>

    /** The keys of one chat's rows, a page after [afterRow], which starts at 0. */
    @Query(
        "SELECT row_id, kind, provider_id, date_ms, box, thread_id, party_mark, is_read FROM message " +
            "WHERE chat_key = :chatKey AND row_id > :afterRow ORDER BY row_id LIMIT :limit",
    )
    suspend fun chatRowKeys(
        chatKey: String,
        afterRow: Long,
        limit: Int,
    ): List<RowKey>
}
