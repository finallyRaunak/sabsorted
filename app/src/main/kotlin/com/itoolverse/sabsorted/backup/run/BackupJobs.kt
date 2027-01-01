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
internal const val AGAIN_WORK = "backup-again"

private const val WEEK_DAYS = 7L

interface BackupScheduler {
    /** The weekly job and the daily look for a late one. Safe at every start. */
    fun schedule()

    /** One more try, soon, of a backup that a process left. */
    fun again()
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

    override fun again() {
        val constraints = Constraints.Builder().setRequiresBatteryNotLow(true).build()
        val request = OneTimeWorkRequest.Builder(AgainBackupWorker::class.java).setConstraints(constraints).build()
        manager().enqueueUniqueWork(AGAIN_WORK, ExistingWorkPolicy.KEEP, request)
    }
}
