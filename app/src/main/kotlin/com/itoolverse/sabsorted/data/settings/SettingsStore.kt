package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/** The settings file could not be read. Defaults are never shown in its place. */
class SettingsUnavailable : Exception("settings unavailable")

interface SettingsRepository {
    /** The settings now and after each change. Throws [SettingsUnavailable] when they cannot be read. */
    val settings: Flow<AppSettings>

    /** False when nothing could be saved. */
    suspend fun update(change: (AppSettings) -> AppSettings): Boolean
}

/**
 * A damaged [file] is kept in [damagedFolder]; the defaults then stand and [phoneState] says so, which stops
 * automatic removal from the bin (DATA-40). [onReset] is then called, once at most; it must not wait for the
 * settings.
 */
class SettingsStore(
    file: File,
    damagedFolder: File,
    private val phoneState: PhoneStateRepository,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val onReset: () -> Unit = {},
) : SettingsRepository {
    // Where the defaults cannot be written the damage is found again at each read, and whoever is told reads.
    private val isResetTold = AtomicBoolean()

    // One save and the note of its switch at a time, so that the note is of the last one. Never taken by [reset],
    // which is called from inside a save.
    private val saving = Mutex()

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

    override suspend fun update(change: (AppSettings) -> AppSettings): Boolean =
        saving.withLock {
            var isOff = false
            val isSaved = preferences.update { before -> change(before).also { isOff = !it.weeklyBackup } }
            // Every way the switch is changed comes by here. Each save brings the note up to what was saved, so
            // that one which failed is made up; the save itself stands either way.
            if (isSaved) phoneState.update { it.copy(isBackupSwitchedOff = isOff) }
            isSaved
        }

    // Damaged settings do not switch on again what was switched off.
    private fun afterReset(isBackupOff: Boolean): Preferences {
        val preferences = mutablePreferencesOf()
        val defaults = AppSettings()
        SETTINGS_FIELDS.forEach { it.write(defaults, defaults.copy(weeklyBackup = !isBackupOff), preferences) }
        return preferences
    }

    /**
     * Noted before the defaults replace the file, so that a process that dies in between finds the damage
     * again. The library's handler cannot suspend, so this blocks its background thread.
     */
    private fun reset(): Preferences {
        var isBackupOff = false
        val noted =
            runBlocking {
                phoneState.update {
                    isBackupOff = it.isBackupSwitchedOff
                    it.copy(settingsWereReset = true, purgeSuspended = true, confirmedBinLimit = null)
                }
            }
        if (!noted) throw IOException("the reset could not be noted")
        if (isResetTold.compareAndSet(false, true)) onReset()
        return afterReset(isBackupOff)
    }
}
