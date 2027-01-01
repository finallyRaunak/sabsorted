// When backups run. No job has an input: each reads what there is to do from user.db.

package com.itoolverse.sabsorted.backup.run

import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

internal const val WEEKLY_WORK = "weekly"
internal const val OVERDUE_WORK = "overdue"
internal const val NOW_WORK = "backup-now"

private const val WEEK_DAYS = 7L

interface BackupScheduler {
    /** The weekly job and the daily look for a late one. Safe at every start. */
    fun schedule()

    /** With [afterRunning], one more is made after a job that is running now. */
    fun now(afterRunning: Boolean)
}

// No retry rule: Android refuses one on a job that waits for the phone to be idle.
internal fun weeklyRequest(): PeriodicWorkRequest =
    PeriodicWorkRequest
        .Builder(WeeklyBackupWorker::class.java, WEEK_DAYS, TimeUnit.DAYS)
        .setConstraints(
            Constraints
                .Builder()
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .setRequiresBatteryNotLow(true)
                .build(),
        ).build()

internal fun overdueRequest(): PeriodicWorkRequest =
    PeriodicWorkRequest
        .Builder(OverdueBackupWorker::class.java, 1, TimeUnit.DAYS)
        .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
        .build()

/** [manager] is asked for only when used, so that WorkManager starts no earlier. */
class WorkBackupScheduler(
    private val manager: () -> WorkManager,
) : BackupScheduler {
    override fun schedule() {
        val policy = ExistingPeriodicWorkPolicy.UPDATE
        manager().enqueueUniquePeriodicWork(WEEKLY_WORK, policy, weeklyRequest())
        manager().enqueueUniquePeriodicWork(OVERDUE_WORK, policy, overdueRequest())
    }

    override fun now(afterRunning: Boolean) {
        val policy = if (afterRunning) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        val request = OneTimeWorkRequest.Builder(BackupNowWorker::class.java).build()
        manager().enqueueUniqueWork(NOW_WORK, policy, request)
    }
}
