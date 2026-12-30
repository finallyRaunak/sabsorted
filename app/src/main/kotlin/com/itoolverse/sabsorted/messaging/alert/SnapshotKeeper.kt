// Keeps the alert snapshot a copy of user.db and the settings.

package com.itoolverse.sabsorted.messaging.alert

import androidx.room3.withReadTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** What the SIMs in the phone say of their country, by subscription id. Null when they cannot be asked. */
fun interface ToldCountries {
    suspend fun ofSims(): Map<Int, String>?
}

/** The only one that rewrites the snapshot. One of it in the process. */
class SnapshotKeeper(
    private val file: AlertStateFile,
    private val databases: DatabaseAccess,
    private val settings: SettingsRepository,
    private val phoneState: PhoneStateRepository,
    private val sims: ToldCountries,
) {
    // A rebuild in the middle of a change would put back what the change has just lifted.
    private val lock = Mutex()

    /** Rewrites the file, at a start. False when it stays as it was, as when a part cannot be read. */
    suspend fun refresh(): Boolean = lock.withLock { rebuild() }

    /**
     * Saves a decision or setting with [write], which says whether it was saved, and brings the file up to it.
     * After a failed write the file is put back from what is saved. [write] must not call this again.
     */
    suspend fun around(
        change: AlertChange,
        write: suspend () -> Boolean,
    ): Boolean =
        lock.withLock {
            // A file that cannot take the louder state goes, as without one everything alerts.
            change.early?.let { early -> if (!file.update { it?.let(early) }) file.delete() }
            try {
                write()
            } finally {
                withContext(NonCancellable) { rebuild() }
            }
        }

    // No failure is passed on: it could quote what was being read, or take the place of the write's own.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun rebuild(): Boolean =
        try {
            val saved = databases.user { it.alertLists() }
            if (saved == null) {
                false
            } else {
                val chosen = settings.settings.first()
                val phone = phoneState.state.first()
                val told = sims.ofSims()
                file.update { before ->
                    saved.copy(
                        simCountries = (told ?: before?.simCountries.orEmpty()) + phone.simCountries,
                        privacy =
                            AlertPrivacy(
                                appLock = phone.appLock,
                                hideOnLockScreen = chosen.hideOnLockScreen,
                                copyCodesAutomatically = chosen.copyCodesAutomatically,
                                copyCodesWhileLocked = chosen.copyCodesWhileLocked,
                                copyButtonInAlerts = chosen.copyButtonInAlerts,
                            ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            false
        }

    private suspend fun UserDatabase.alertLists(): AlertState =
        withReadTransaction {
            val rules = dao().senderRules().filter { it.removedAt == null }

            fun on(list: SenderList) = rules.filter { it.list == list }.map { it.senderKey }.toSet()
            AlertState(
                blocked = on(SenderList.BLOCKED),
                muted = on(SenderList.MUTED),
                trusted = on(SenderList.TRUSTED),
                spam =
                    dao()
                        .spamRules()
                        .filter { it.ruleType == SpamRuleType.SENDER && it.removedAt == null }
                        .map { it.value }
                        .toSet(),
                mutedGroups =
                    dao()
                        .allChatDecisions()
                        .filter { it.mutedAt != null }
                        .map { it.chatKey }
                        .toSet(),
            )
        }
}
