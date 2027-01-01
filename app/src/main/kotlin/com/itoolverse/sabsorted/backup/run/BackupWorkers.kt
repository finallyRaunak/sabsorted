// The jobs of backups, made by WorkManager.

package com.itoolverse.sabsorted.backup.run

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkerParameters

/** Implemented by the application: how a worker, which is made by WorkManager, gets at backups. */
interface BackupSource {
    fun backupRunner(): BackupRunner

    /** False while the app keeps to receiving, as it ended itself by an error twice: a later job does the work. */
    fun mayDoLongWork(): Boolean

    /** What the weekly job does first, whether backup is on or not: the clock, old codes and due removals. */
    suspend fun beforeWeeklyBackup()
}

// Android ends a job after about 10 minutes, and before version 12 does not say why.
private const val TIME_UP_MS = 9L * 60 * 1_000 + 30_000

/** [stopReason] is null where Android does not give one. */
internal fun isOutOfTime(
    stopReason: Int?,
    ranMs: Long,
) = if (stopReason == null) ranMs >= TIME_UP_MS else stopReason == WorkInfo.STOP_REASON_TIMEOUT

/** Every end is a success to WorkManager: what went wrong is noted, and the next job tries again. */
abstract class BackupWorker(
    context: Context,
    params: WorkerParameters,
    private val reason: RunReason,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = applicationContext as? BackupSource ?: return Result.failure()
        if (source.mayDoLongWork()) run(source)
        return Result.success()
    }

    private suspend fun run(source: BackupSource) {
        val began = SystemClock.elapsedRealtime()
        if (reason == RunReason.WEEKLY) source.beforeWeeklyBackup()
        source.backupRunner().run(reason) {
            val told = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopReason else null
            isStopped && isOutOfTime(told, SystemClock.elapsedRealtime() - began)
        }
    }
}

class WeeklyBackupWorker(
    context: Context,
    params: WorkerParameters,
) : BackupWorker(context, params, RunReason.WEEKLY)

class OverdueBackupWorker(
    context: Context,
    params: WorkerParameters,
) : BackupWorker(context, params, RunReason.OVERDUE)

class AgainBackupWorker(
    context: Context,
    params: WorkerParameters,
) : BackupWorker(context, params, RunReason.AGAIN)
