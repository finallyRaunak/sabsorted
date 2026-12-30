package com.itoolverse.sabsorted.messaging.send

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.sync.UniqueWork
import java.util.concurrent.TimeUnit

internal const val RESULT_WAIT_WORK = "send-result-wait"

/** How long a result is waited for, in running time. */
internal const val RESULT_WAIT_MS = 10 * 60_000L

/**
 * The one delayed job that ends a wait for results. A job that cannot be made or removed is left to the next
 * start, which looks at every wait again.
 */
class ResultWait(
    private val work: UniqueWork,
) {
    /** In place of the job there is, if any. */
    suspend fun after(delayMs: Long) {
        orNull {
            val request =
                OneTimeWorkRequest
                    .Builder(ResultWaitWorker::class.java)
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .build()
            work.enqueue(RESULT_WAIT_WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }

    suspend fun none() {
        orNull { work.cancel(RESULT_WAIT_WORK) }
    }
}
