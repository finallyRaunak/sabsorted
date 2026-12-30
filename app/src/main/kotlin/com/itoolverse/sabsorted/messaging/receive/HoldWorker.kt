// When held messages are tried again, by one job of WorkManager that is given nothing but its name.

package com.itoolverse.sabsorted.messaging.receive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkerParameters
import com.itoolverse.sabsorted.data.sync.UniqueWork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.math.abs

internal const val HELD_WORK = "held-messages"

// The delays in minutes, and how long a message has waited when each is over: 1, 1 + 5, 1 + 5 + 15.
private const val FIRST = 1L
private const val SECOND = 5L
private const val SECOND_UNTIL = 6L
private const val THIRD = 15L
private const val THIRD_UNTIL = 21L
private const val FOURTH = 60L
private const val FOURTH_UNTIL = 81L
private const val LONGEST_DELAY = 6 * 60L

/** After a wait shorter than the first of each pair, in minutes, the next try comes after the second. */
private val DELAYS = listOf(FIRST to FIRST, SECOND_UNTIL to SECOND, THIRD_UNTIL to THIRD, FOURTH_UNTIL to FOURTH)

// By how long the newest one has waited, so that nothing has to be noted anywhere: tries that are on time
// come after 1, 5, 15 and 60 minutes, then every 6 hours.
private fun delayMinutes(waitedMs: Long): Long {
    val waited = TimeUnit.MILLISECONDS.toMinutes(abs(waitedMs))
    return DELAYS.firstOrNull { waited < it.first }?.second ?: LONGEST_DELAY
}

/**
 * Tries held messages and sets the job for the next try, none when nothing waits. Never on the main thread.
 * [waitingSince] is [HoldRetry.waitingSince].
 */
class HeldRetries(
    private val waitingSince: () -> Long?,
    private val work: UniqueWork,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** At each start, each opening of the app and after a message was held. */
    fun now() {
        // Held over both, so that a run that found nothing never cancels the job of a later one.
        synchronized(lock) {
            val since = waitingSince()
            receiving {
                if (since == null) work.cancel(HELD_WORK) else plan(since, ExistingWorkPolicy.REPLACE)
            }
        }
    }

    /**
     * From the job itself, which must neither cancel nor take the place of the run it is in. A job that was
     * stopped has had its place taken, and sets none.
     */
    fun fromWorker(isStopped: () -> Boolean = { false }) {
        synchronized(lock) {
            val since = waitingSince()
            if (since != null && !isStopped()) receiving { plan(since, ExistingWorkPolicy.APPEND_OR_REPLACE) }
        }
    }

    private fun plan(
        since: Long,
        policy: ExistingWorkPolicy,
    ) {
        val request =
            OneTimeWorkRequest
                .Builder(HoldWorker::class.java)
                .setInitialDelay(delayMinutes(clock() - since), TimeUnit.MINUTES)
                .build()
        work.enqueue(HELD_WORK, policy, request)
    }

    private companion object {
        /** One for the process. */
        val lock = Any()
    }
}

/** Implemented by the application: how a worker, which is made by WorkManager, gets at the held messages. */
interface HeldSource {
    fun heldRetries(): HeldRetries
}

internal fun runHeld(
    app: Any,
    isStopped: () -> Boolean,
): ListenableWorker.Result {
    val source = app as? HeldSource ?: return ListenableWorker.Result.failure()
    source.heldRetries().fromWorker(isStopped)
    return ListenableWorker.Result.success()
}

class HoldWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) { runHeld(applicationContext) { isStopped } }
}
