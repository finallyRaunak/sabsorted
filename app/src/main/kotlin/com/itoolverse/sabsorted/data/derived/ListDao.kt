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
    /**
     * Rows listed later than the store dates them, which a walk down the store would reach too late: those listed
     * at [atLeast] or after and below the given position, newest first.
     */
    @Query(
        "SELECT * FROM message WHERE list_date_ms >= :atLeast AND list_date_ms <= :beforeDateMs " +
            "AND (list_date_ms < :beforeDateMs OR row_id < :beforeRow) AND list_date_ms > date_ms " +
            "ORDER BY list_date_ms DESC, row_id DESC LIMIT :limit",
    )
    suspend fun listedLate(
        atLeast: Long,
        beforeDateMs: Long,
        beforeRow: Long,
        limit: Int,
    ): List<MessageRow>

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
