// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import java.io.File

/** Both stores on real files under [folder]. [restart] is what a new process would see. */
internal class TestStores(
    private val folder: File,
) {
    val settingsFile = File(folder, "settings.preferences_pb")
    val phoneStateFile = File(folder, "phone_state.preferences_pb")
    val damaged = File(folder, "damaged")

    private var scope = newScope()
    var phoneState = openPhoneState()
        private set
    var settings = openSettings()
        private set

    fun restart() {
        close()
        scope = newScope()
        phoneState = openPhoneState()
        settings = openSettings()
    }

    fun close() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    /** Writes keys as another version of the app might have. */
    fun writeRaw(
        file: File,
        change: (MutablePreferences) -> Unit,
    ) = withRaw(file) { store ->
        store.edit {
            change(it)
            // Every file the app writes holds this.
            it[intPreferencesKey("format")] = 1
        }
    }

    fun readRaw(file: File): Map<String, Any> =
        withRaw(file) { store ->
            store.data
                .first()
                .asMap()
                .mapKeys { it.key.name }
        }

    private fun <T> withRaw(
        file: File,
        use: suspend (DataStore<Preferences>) -> T,
    ): T {
        close()
        val own = newScope()
        val result =
            runBlocking {
                use(PreferenceDataStoreFactory.create(scope = own) { file }).also {
                    own.coroutineContext.job.cancelAndJoin()
                }
            }
        restart()
        return result
    }

    private fun newScope() = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun openPhoneState() = PhoneStateStore(phoneStateFile, damaged, scope)

    private fun openSettings() = SettingsStore(settingsFile, damaged, phoneState, scope)
}
