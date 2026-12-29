// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One preferences file that holds a state class, and what its callers see when it cannot be used.

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.core.FileStorage
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

/**
 * Only one of these may be open on a file at a time, until its scope has ended. [unavailable] makes what
 * [values] throws; it carries nothing of the file.
 *
 * A damaged file is copied to [damaged] first, then [replacement] gives what takes its place. If either
 * throws, the file stays as it is and is tried again at the next read.
 */
@Suppress("LongParameterList") // Each is one thing a file differs by.
internal class PreferencesFile<S>(
    file: File,
    scope: CoroutineScope,
    private val defaults: S,
    private val fields: List<PreferenceField<S, *>>,
    private val unavailable: () -> Exception,
    damaged: DamagedFolder,
    replacement: () -> Preferences,
) {
    private val store: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler =
                ReplaceFileCorruptionHandler {
                    damaged.keepCopy(file)
                    replacement()
                },
            scope = scope,
            storage = FileStorage(MarkedPreferences) { file },
        )

    val values: Flow<S> =
        store.data
            .map { fields.read(defaults, it) }
            .catch { throw if (it is IOException) unavailable() else it }
            .distinctUntilChanged()

    /** False when the file could not be read or written; it then holds what it held. */
    suspend fun update(change: (S) -> S): Boolean =
        try {
            store.edit { preferences ->
                val before = fields.read(defaults, preferences)
                val after = change(before)
                fields.forEach { it.write(before, after, preferences) }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            false
        }
}
