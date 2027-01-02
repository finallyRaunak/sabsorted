// Backup is on by default: it turns itself on once, on a phone that never had it. The switch and the key are
// changed under one lock, here and by the person's own acts.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class FirstOn(
    private val parts: RunnerParts,
) {
    /** One change of the switch or the key at a time, so that none is based on what another is replacing. */
    val switching = Mutex()

    // The key file tells of no change by itself.
    private val changes = MutableStateFlow(0)
    val keyChanges: StateFlow<Int> = changes.asStateFlow()

    fun keyChanged() = changes.update { it + 1 }

    /**
     * Turns backup on, without a passphrase, where all of [isWanted] and the first import hold. True when it did
     * so now. Only a phone that never had backup is touched: a passphrase, set or lost, stays.
     */
    suspend fun turnOn(): Boolean =
        switching.withLock {
            val isTurned = isWanted() && isImported() && !isRestoring() && parts.keyFile.write(Protection.None)
            if (isTurned) keyChanged()
            isTurned
        }

    /**
     * For "Back up now" on a phone that never had backup: the key of a backup without a passphrase, which turns
     * nothing on. Where the settings or the phone's state were reset, the switch would read as on, and is set off
     * first. No key is made where that cannot be done; the run then fails for want of one.
     */
    suspend fun keyForTap() =
        switching.withLock {
            val isNone = parts.keyFile.state() == KeyState.NEVER_ON
            if (isNone && isOffOrTrusted() && parts.keyFile.write(Protection.None)) keyChanged()
        }

    private suspend fun isOffOrTrusted(): Boolean =
        try {
            !isSwitchOn() || !wasReset() || parts.settings.update { it.copy(weeklyBackup = false) }
        } catch (ignored: SettingsUnavailable) {
            false
        } catch (ignored: PhoneStateUnavailable) {
            false
        }

    // Reading the settings is what finds damage, and notes it in the phone's state: asked before [wasReset].
    private suspend fun isSwitchOn() =
        parts.settings.settings
            .first()
            .weeklyBackup

    private suspend fun wasReset() = resets.first()

    // Whether the settings or the phone's state were ever reset.
    private val resets
        get() =
            parts.alerts.phone.state
                .map { it.settingsWereReset || it.phoneStateWasReset }

    /** Whether nothing was ever reset, as it is now and after each change. Not so where that cannot be told. */
    val isNothingReset: Flow<Boolean> get() = resets.map { !it }.catch { emit(false) }.distinctUntilChanged()

    /** Until the first import has finished. The database tells of its own writes, so nothing polls. */
    suspend fun awaitImport() {
        parts.databases
            .observeDerived { it.invalidationTracker.createFlow("sync_state").map { Any() } }
            .first { isImported() }
    }

    // No restore is overtaken, and where that cannot be told there may be one.
    private suspend fun isRestoring() = parts.databases.user { it.backups().isRestoreUnfinished() } != false

    private suspend fun isImported() =
        parts.databases.derived { it.dao().state(SyncKey.IMPORT_FINISHED) != null } == true

    /**
     * Never had backup, has the SMS role, and did not switch it off. Where the settings or the phone's state
     * cannot be read, or were reset, that last is not known, and nothing is turned on.
     */
    suspend fun isWanted(): Boolean {
        if (parts.keyFile.state() != KeyState.NEVER_ON || !parts.access.isReady()) return false
        return try {
            isSwitchOn() && !wasReset()
        } catch (ignored: SettingsUnavailable) {
            false
        } catch (ignored: PhoneStateUnavailable) {
            false
        }
    }
}
