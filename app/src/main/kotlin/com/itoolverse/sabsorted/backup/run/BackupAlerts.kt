// What the person is told of backups, each once until a backup is good again.

package com.itoolverse.sabsorted.backup.run

import com.itoolverse.sabsorted.data.settings.BackupAlert
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.PhoneStateUnavailable
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlinx.coroutines.flow.first

internal const val OLD_AFTER_MS = 14L * 24 * 60 * 60 * 1_000

private val QUIET =
    setOf(BackupProblem.NO_ROLE, BackupProblem.RESTORE_RUNNING, BackupProblem.NOTHING_TO_BACK_UP)

class BackupAlerts(
    private val alerts: () -> MessageAlerts,
    internal val phone: PhoneStateRepository,
) {
    /**
     * After an automatic run that made no backup. [goodSince] is when the last good one was made, or when one
     * was first wanted. Without the role, and beside a restore, backup only waits. A phone with no message has
     * nothing to lose.
     */
    suspend fun failed(
        problem: BackupProblem,
        goodSince: Long,
        now: Long,
    ) {
        if (problem in QUIET) return
        if (problem == BackupProblem.LOW_STORAGE || problem == BackupProblem.LOW_WORKING_STORAGE) {
            tell(BackupAlert.PAUSED, ProblemKind.BACKUP_PAUSED)
        } else {
            tell(BackupAlert.FAILED, ProblemKind.BACKUP_FAILED)
        }
        if (now - goodSince >= OLD_AFTER_MS) tell(BackupAlert.OLD, ProblemKind.BACKUP_OLD)
    }

    /** After a good backup, or an answer: [isAsked] while the person has yet to say what to keep. */
    suspend fun good(isAsked: Boolean) {
        off()
        if (isAsked) tell(BackupAlert.SMALLER, ProblemKind.BACKUP_SMALLER) else answered()
    }

    /** Nothing is told any more of backups that failed, waited or grew old. */
    suspend fun off() {
        listOf(ProblemKind.BACKUP_FAILED, ProblemKind.BACKUP_PAUSED, ProblemKind.BACKUP_OLD).forEach(::remove)
        forget(setOf(BackupAlert.FAILED, BackupAlert.PAUSED, BackupAlert.OLD))
    }

    /** The question about a much smaller backup is over. */
    suspend fun answered() {
        remove(ProblemKind.BACKUP_SMALLER)
        forget(setOf(BackupAlert.SMALLER))
    }

    private fun remove(kind: ProblemKind) = alerts().remove(AlertKey.Problem(kind))

    // While the phone's state cannot be read, nothing is told, or it would be told at every run.
    private suspend fun tell(
        alert: BackupAlert,
        kind: ProblemKind,
    ) {
        val told =
            try {
                phone.state.first().backupTold
            } catch (ignored: PhoneStateUnavailable) {
                return
            }
        if (alert in told) return
        alerts().problem(AlertKey.Problem(kind), null)
        phone.update { it.copy(backupTold = it.backupTold + alert) }
    }

    private suspend fun forget(alerts: Set<BackupAlert>) {
        phone.update { it.copy(backupTold = it.backupTold - alerts) }
    }
}
