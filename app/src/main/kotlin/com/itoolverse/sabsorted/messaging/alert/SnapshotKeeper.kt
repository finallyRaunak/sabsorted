// Keeps the alert snapshot a copy of user.db and the settings.

package com.itoolverse.sabsorted.messaging.alert

import androidx.room3.withReadTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.anyAbroadOf
import com.itoolverse.sabsorted.data.store.countryCodeOf
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/**
 * What each SIM in the phone says of its country, by subscription id, null for one that names none. Null as a
 * whole when the SIMs cannot be asked.
 */
fun interface ToldCountries {
    suspend fun ofSims(): Map<Int, String?>?
}

// Spaced out, and few: after them the next change or start brings the file up.
private const val SOON_MS = 5_000L
private const val LATER_MS = 60_000L
private const val LAST_MS = 600_000L
private val RETRY_WAITS_MS = listOf(SOON_MS, LATER_MS, LAST_MS)

/**
 * The only one that rewrites the snapshot. One of it in the process. A change that leaves the file behind the
 * decisions owes it a rebuild: tried on [scope] as soon as user.db answers, then after it has stopped answering
 * and answers again, and each time at the latest after the next of [retryWaitsMs]. The file is written on [io],
 * so that a screen may call this from the main thread.
 */
@Suppress("LongParameterList") // What it reads and writes, and where and how it tries again.
class SnapshotKeeper(
    private val file: AlertStateFile,
    private val databases: DatabaseAccess,
    private val settings: SettingsRepository,
    private val phoneState: PhoneStateRepository,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val retryWaitsMs: List<Long> = RETRY_WAITS_MS,
    private val sims: ToldCountries,
) {
    // A rebuild in the middle of a change would put back what the change has just lifted.
    private val lock = Mutex()

    // Under [lock].
    private var owed: Job? = null

    /** Rewrites the file, at a start. False when it stays as it was, as when the decisions cannot be read. */
    suspend fun refresh(): Boolean = lock.withLock { rebuild() }

    /**
     * Saves a decision or setting with [write], which says whether it was saved, and brings the file up to it.
     * After a failed write the file is put back from what is saved. [write] must not call this again. It is not
     * called, and false returned, when a louder change cannot be kept from a quieter file.
     */
    suspend fun around(
        change: AlertChange,
        write: suspend () -> Boolean,
    ): Boolean =
        lock.withLock {
            var isKept = true
            try {
                change.early?.let { early ->
                    // A file that cannot take the louder state goes, as without one everything alerts.
                    isKept = withContext(io) { file.update { it?.let(early) } || file.delete() }
                }
                isKept && write()
            } finally {
                // Also when cancelled with the louder state already in the file.
                if (isKept) withContext(NonCancellable) { if (!rebuild()) owe() }
            }
        }

    // Under [lock]. One set of tries at a time, begun anew by each failure, and none that goes on for ever. It
    // waits without holding a database, and keeps nothing awake.
    private fun owe() {
        owed?.cancel()
        owed =
            scope.launch {
                for ((tries, waitMs) in retryWaitsMs.withIndex()) {
                    awaitAnswer(waitMs, isAnyEnough = tries == 0)
                    if (refresh()) break
                }
            }
    }

    // Returns early at an answer of user.db; unless [isAnyEnough], only at one that follows none, as a file that
    // cannot be written would otherwise be tried again at once.
    private suspend fun awaitAnswer(
        limitMs: Long,
        isAnyEnough: Boolean,
    ) {
        withTimeoutOrNull(limitMs) {
            readable {
                databases
                    .observeUser { it.dao().observeList(SenderList.BLOCKED) }
                    .dropWhile { !isAnyEnough && it != null }
                    .first { it != null }
            } ?: awaitCancellation()
        }
    }

    private suspend fun rebuild(): Boolean {
        val saved = readable { databases.user { it.alertLists() } } ?: return false
        // Without the settings the lists are still brought up to date.
        val chosen = readable { settings.settings.first() }
        val phone = readable { phoneState.state.first() }
        val told = readable { sims.ofSims() }
        return withContext(io) { file.update { before -> saved.with(before, chosen, phone, told) } }
    }

    // No failure is passed on: it could quote what was being read, or take the place of the write's own.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun <T> readable(read: suspend () -> T): T? =
        try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            null
        }

    // What could not be read stays as it was, and without a file is what hides most.
    private fun AlertState.with(
        before: AlertState?,
        chosen: AppSettings?,
        phone: PhoneState?,
        told: Map<Int, String?>?,
    ): AlertState {
        val set = phone?.simCountries.orEmpty()
        // An empty answer is no answer: at a start the SIMs may not be loaded yet.
        val present = told?.takeIf { it.isNotEmpty() }
        val named = present.orEmpty().mapNotNull { (sim, iso) -> countryCodeOf(iso)?.let { sim to it } }.toMap()
        val countries = before?.simCountries.orEmpty() + named + set
        // As the lists judge it, by the SIMs that are in; a country the person set for one counts as well.
        // Not known is never "no", as then alerts only sound more.
        val abroad =
            if (present == null) {
                before?.anyAbroad != false || anyAbroadOf(set.values.toList()) == true
            } else {
                anyAbroadOf(present.values + present.keys.map { countries[it] }) == true
            }
        // While one is abroad the lists assume nothing of a SIM that names no country, so India, once said, is
        // not kept for it.
        val unnamed = present.orEmpty().keys - named.keys - set.keys
        val kept = countries.filterNot { (sim, iso) -> abroad && sim in unnamed && anyAbroadOf(listOf(iso)) == false }
        val known = before.privacy()
        return copy(
            simCountries = kept,
            anyAbroad = abroad,
            privacy =
                AlertPrivacy(
                    appLock = phone?.appLock ?: known.appLock,
                    hideOnLockScreen = chosen?.hideOnLockScreen ?: known.hideOnLockScreen,
                    copyCodesAutomatically = chosen?.copyCodesAutomatically ?: known.copyCodesAutomatically,
                    copyCodesWhileLocked = chosen?.copyCodesWhileLocked ?: known.copyCodesWhileLocked,
                    copyButtonInAlerts = chosen?.copyButtonInAlerts ?: known.copyButtonInAlerts,
                ),
        )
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
