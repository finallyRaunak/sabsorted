// The ways by which what is saved elsewhere reaches the keeper of the alert snapshot.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.repository.DecisionChange
import com.itoolverse.sabsorted.data.repository.DecisionHook
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** A decision is in the file at once. [keeper] is asked for only when one is made. */
class SnapshotDecisionHook(
    private val keeper: () -> SnapshotKeeper,
) : DecisionHook {
    override suspend fun around(
        change: DecisionChange,
        write: suspend () -> Boolean,
    ) = keeper().around(change.alerted(), write)

    private fun DecisionChange.alerted() =
        when (this) {
            is DecisionChange.OnList -> AlertChange.onList(senderKey, list, listed)
            is DecisionChange.GroupMuted -> AlertChange.groupMuted(chatKey, muted)
            DecisionChange.MarkedSpam -> AlertChange.quieter()
            DecisionChange.NotSpam -> AlertChange.notSpam()
            is DecisionChange.SpamRuleRemoved -> AlertChange.spamRuleRemoved(senderKey)
            DecisionChange.Undone -> AlertChange.undo()
        }
}

/**
 * The settings, as all but the keeper see them: a change of what the alerts show or do is in the file at once.
 * [store] is the settings themselves, which are also what the keeper is given, as one that wrote through here
 * would wait for itself.
 */
class SnapshottedSettings(
    private val store: SettingsRepository,
    private val keeper: () -> SnapshotKeeper,
) : SettingsRepository {
    // What a change makes of the settings is worked out before it is saved, so no other may come in between.
    private val turn = Mutex()

    override val settings = store.settings

    override suspend fun update(change: (AppSettings) -> AppSettings) =
        turn.withLock {
            val before = read()
            val after = before?.let(change)
            if (before != null && after?.forAlerts() == before.forAlerts()) {
                store.update(change)
            } else {
                // Not known what it changes: all is hidden until it is saved.
                keeper().around(AlertChange.settings(after ?: HIDES_ALL)) { store.update(change) }
            }
        }

    // What was thrown is of the settings file, and the save says by itself whether that can be written.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun read(): AppSettings? =
        try {
            store.settings.first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            null
        }

    private fun AppSettings.forAlerts() =
        listOf(hideOnLockScreen, copyCodesAutomatically, copyCodesWhileLocked, copyButtonInAlerts)

    private companion object {
        val HIDES_ALL =
            AppSettings(
                hideOnLockScreen = true,
                copyCodesAutomatically = false,
                copyCodesWhileLocked = false,
                copyButtonInAlerts = false,
            )
    }
}

/**
 * For those who find that something the file holds was replaced or renamed. Returns at once, as they may be
 * inside a database or a change that a refresh waits for; the file follows on [scope].
 */
class SnapshotRefresh(
    private val scope: CoroutineScope,
    private val keeper: () -> SnapshotKeeper,
) : () -> Unit {
    override fun invoke() {
        scope.launch { keeper().refresh() }
    }
}
