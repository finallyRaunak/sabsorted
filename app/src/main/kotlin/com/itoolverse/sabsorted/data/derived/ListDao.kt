// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import androidx.room3.Dao
import androidx.room3.Query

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
}
