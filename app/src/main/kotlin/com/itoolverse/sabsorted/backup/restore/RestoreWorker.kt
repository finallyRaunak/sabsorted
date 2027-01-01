// Goes on with a restore in the background. Takes no input: what to do is read from user.db.

package com.itoolverse.sabsorted.backup.restore

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkerParameters
import com.itoolverse.sabsorted.data.sync.UniqueWork

internal const val RESTORE_WORK = "restore"

/** Implemented by the application, as workers are made by WorkManager. */
interface RestoreSourceProvider {
    suspend fun restores(): Restores

    /** False while the app keeps to receiving, as it ended itself by an error twice: a later job does the work. */
    fun mayDoLongWork(): Boolean
}

class RestoreWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = applicationContext as? RestoreSourceProvider ?: return Result.failure()
        // One that waits is taken up again at the next start, or by the person.
        if (source.mayDoLongWork()) source.restores().goOn()
        return Result.success()
    }
}

/** Appended after a run that is ending, so that one written down meanwhile is not left lying. */
fun scheduleRestore(work: UniqueWork) =
    work.enqueue(
        RESTORE_WORK,
        ExistingWorkPolicy.APPEND_OR_REPLACE,
        OneTimeWorkRequest.Builder(RestoreWorker::class.java).build(),
    )

/** The start step of a restore: it only clears what was left and schedules, and reads nothing of a file. */
suspend fun startRestore(
    restores: RestoreEngine,
    work: UniqueWork,
) {
    restores.clearLeftovers()
    if (restores.isUnfinished()) scheduleRestore(work)
}
