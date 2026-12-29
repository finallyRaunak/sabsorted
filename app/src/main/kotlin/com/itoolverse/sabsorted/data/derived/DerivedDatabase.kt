// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.derived

import androidx.room3.Database
import androidx.room3.RoomDatabase

const val DERIVED_VERSION = 1

@Database(
    entities = [
        MessageRow::class,
        ExtractedValueRow::class,
        SearchRow::class,
        KnownContactRow::class,
        SyncStateRow::class,
    ],
    version = DERIVED_VERSION,
)
abstract class DerivedDatabase : RoomDatabase() {
    abstract fun dao(): DerivedDao

    abstract fun search(): SearchDao

    abstract fun lists(): ListDao
}
