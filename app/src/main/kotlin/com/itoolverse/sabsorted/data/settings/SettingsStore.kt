// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException

/** The settings file could not be read. Defaults are never shown in its place. */
class SettingsUnavailable : Exception("settings unavailable")

interface SettingsRepository {
    /** The settings now and after each change. Throws [SettingsUnavailable] when they cannot be read. */
    val settings: Flow<AppSettings>

    /** False when nothing could be saved. */
    suspend fun update(change: (AppSettings) -> AppSettings): Boolean
}

/**
 * [file] ends in `.preferences_pb`. A damaged one is kept in [damagedFolder]; the defaults then stand and
 * [phoneState] says so, which stops automatic removal from the bin (DATA-40).
 */
class SettingsStore(
    file: File,
    damagedFolder: File,
    private val phoneState: PhoneStateRepository,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
) : SettingsRepository {
    private val preferences =
        PreferencesFile(
            file,
            scope,
            AppSettings(),
            SETTINGS_FIELDS,
            ::SettingsUnavailable,
            DamagedFolder(damagedFolder),
            ::reset,
        )

    override val settings: Flow<AppSettings> = preferences.values

    override suspend fun update(change: (AppSettings) -> AppSettings) = preferences.update(change)

    /**
     * Noted before the defaults replace the file, so that a process that dies in between finds the damage
     * again. The library's handler cannot suspend, so this blocks its background thread.
     */
    private fun reset(): Preferences {
        val noted =
            runBlocking {
                phoneState.update {
                    it.copy(settingsWereReset = true, purgeSuspended = true, confirmedBinLimit = null)
                }
            }
        if (!noted) throw IOException("the reset could not be noted")
        return emptyPreferences()
    }
}
