// When fetching goes on by itself: a job of WorkManager, or two, that is given nothing but its name.

package com.itoolverse.sabsorted.messaging.mms

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkerParameters
import com.itoolverse.sabsorted.data.sync.UniqueWork
import com.itoolverse.sabsorted.data.user.OperationRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal const val PICTURE_WORK = "picture-messages"

/** For what needs no network, while the job above waits for one. */
internal const val PICTURE_LOCAL_WORK = "picture-messages-local"

/** Marks a job that has no network condition, of either name. */
internal const val LOCAL_ONLY = "picture-messages-offline"

/** A fetch with no result after this long of running time is taken for lost. */
private const val LOST_AFTER_MINUTES = 10L
internal val LOST_AFTER_MS = TimeUnit.MINUTES.toMillis(LOST_AFTER_MINUTES)

private const val FIVE = 5L
private const val QUARTER = 15L
private const val HOUR = 60L
private const val SIX_HOURS = 360L

// Minutes.
private val DELAYS_MS = listOf(1L, FIVE, QUARTER, HOUR, SIX_HOURS).map(TimeUnit.MINUTES::toMillis)
private val SOONEST_MS = TimeUnit.MINUTES.toMillis(1)

/** After the [attempt]th try, which is counted from 1. */
internal fun delayMs(attempt: Int): Long = DELAYS_MS[(attempt - 1).coerceIn(0, DELAYS_MS.lastIndex)]

/**
 * When it may be tried again, or null where nothing was planned. A wait that began later than [now] began before
 * the clock was set back, and is over: it would last as long as the clock was set back.
 */
internal fun OperationRow.nextTry(now: Long): Long? = if (updatedAt > now) nextTryAt?.let { now } else nextTryAt

/** The delay after the one [operation] last waited, where tries are not counted. */
internal fun nextDelayMs(operation: OperationRow): Long {
    val last = operation.nextTryAt?.let { it - operation.updatedAt } ?: 0
    return DELAYS_MS.firstOrNull { it > last } ?: DELAYS_MS.last()
}

/** When something is next to be done. */
internal class Due(
    val atMs: Long,
    val needsNetwork: Boolean,
)

/**
 * Sets the job for what is due first, and none when nothing waits. A job has one set of conditions, so where the
 * first thing to do needs a network, what needs none gets a job of its own and does not wait with it.
 */
internal class DownloadSchedule(
    private val work: UniqueWork,
    private val clock: () -> Long,
) {
    /** The name of the job while it runs: it must neither cancel nor take the place of its own run. */
    var running: String? = null

    val isInJob get() = running != null

    /** The run has no network condition, and may be offline: nothing is fetched or answered in it. */
    var isLocalOnly = false

    fun plan(dues: List<Due>) {
        val first = dues.minByOrNull { it.atMs }
        if (first == null) {
            if (!isInJob) {
                work.cancel(PICTURE_LOCAL_WORK)
                work.cancel(PICTURE_WORK)
            }
            return
        }
        if (first.needsNetwork) {
            dues.filterNot { it.needsNetwork }.minByOrNull { it.atMs }?.let { enqueue(PICTURE_LOCAL_WORK, it) }
        }
        enqueue(PICTURE_WORK, first)
    }

    private fun enqueue(
        name: String,
        due: Due,
    ) {
        val network = if (due.needsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED
        val builder =
            OneTimeWorkRequest
                .Builder(DownloadWorker::class.java)
                .setInitialDelay((due.atMs - clock()).coerceAtLeast(SOONEST_MS), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                // All the job is given: which of the two it is, and whether it was promised a network.
                .addTag(name)
        if (!due.needsNetwork) builder.addTag(LOCAL_ONLY)
        val policy = if (name == running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        work.enqueue(name, policy, builder.build())
    }
}

/** Implemented by the application: how the worker and the receiver of results get at the downloads. */
interface DownloadSource {
    fun downloads(): Downloader
}

class DownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): ListenableWorker.Result =
        withContext(Dispatchers.IO) {
            val source = applicationContext as? DownloadSource ?: return@withContext ListenableWorker.Result.failure()
            val job = if (PICTURE_LOCAL_WORK in tags) PICTURE_LOCAL_WORK else PICTURE_WORK
            source.downloads().due(job, LOCAL_ONLY in tags) { isStopped }
            ListenableWorker.Result.success()
        }
}
