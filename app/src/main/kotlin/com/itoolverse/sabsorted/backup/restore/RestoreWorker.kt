// Goes on with a restore in the background. Takes no input: what to do is read from user.db.

package com.itoolverse.sabsorted.backup.restore

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.itoolverse.sabsorted.data.sync.ManagedWork
import com.itoolverse.sabsorted.data.sync.UniqueWork
import java.util.concurrent.TimeUnit

internal const val RESTORE_WORK = "restore"
internal const val RESTORE_ROOM_WORK = "restore_room"

private const val FIRST_WAIT_MINUTES = 15L
private const val LONGEST_WAIT_MINUTES = 6 * 60L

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

internal suspend fun roomWaitOver(
    source: RestoreSourceProvider,
    work: UniqueWork,
) {
    // One that may do no long work counts nothing: its run does nothing either.
    if (source.mayDoLongWork()) source.restores().countRoomWait()
    scheduleRestore(work)
}

/**
 * Waits for storage and then only counts that wait and has the restore run, so that Android never ends a run for
 * storage getting low
 * again. Takes no input.
 */
class RestoreRoomWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = applicationContext as? RestoreSourceProvider ?: return Result.failure()
        roomWaitOver(source, ManagedWork { WorkManager.getInstance(applicationContext) })
        return Result.success()
    }
}

/**
 * One waits at a time, and a pending one is neither replaced nor put off by another asking. [waitsBefore] of them
 * for this restore were not enough, and this one waits longer.
 */
fun scheduleRestoreWhenRoom(
    work: UniqueWork,
    waitsBefore: Int,
) = work.enqueue(
    RESTORE_ROOM_WORK,
    ExistingWorkPolicy.KEEP,
    OneTimeWorkRequest
        .Builder(RestoreRoomWorker::class.java)
        .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
        .setInitialDelay(minOf(FIRST_WAIT_MINUTES shl waitsBefore, LONGEST_WAIT_MINUTES), TimeUnit.MINUTES)
        .build(),
)

/** The start step of a restore: it only clears what was left and schedules, and reads nothing of a file. */
suspend fun startRestore(
    restores: RestoreEngine,
    work: UniqueWork,
) {
    restores.clearLeftovers()
    if (restores.isUnfinished()) scheduleRestore(work)
}
