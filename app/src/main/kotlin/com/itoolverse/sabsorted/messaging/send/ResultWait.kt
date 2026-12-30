package com.itoolverse.sabsorted.messaging.send

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.sync.UniqueWork
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val RESULT_WAIT_WORK = "send-result-wait"

/** How long a result is waited for, in running time. */
internal const val RESULT_WAIT_MS = 10 * 60_000L

/**
 * The one delayed job that ends a wait for results. WorkManager is called on [calls], one call after the other, so
 * that nothing that sends waits for it. A job that cannot be made or removed is left to the next start, which
 * looks at every wait again.
 */
class ResultWait(
    private val work: UniqueWork,
    private val calls: Executor = Executors.newSingleThreadExecutor(),
) {
    /** In place of the job there is, if any. */
    fun after(delayMs: Long) = enqueue(delayMs, ExistingWorkPolicy.REPLACE)

    /** For a send about to be handed over: a job there already is waits for an older one, and stays. */
    fun unlessThere(delayMs: Long) = enqueue(delayMs, ExistingWorkPolicy.KEEP)

    fun none() = ask { work.cancel(RESULT_WAIT_WORK) }

    private fun enqueue(
        delayMs: Long,
        policy: ExistingWorkPolicy,
    ) = ask {
        val request =
            OneTimeWorkRequest
                .Builder(ResultWaitWorker::class.java)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
        work.enqueue(RESULT_WAIT_WORK, policy, request)
    }

    private fun ask(call: () -> Unit) =
        calls.execute {
            try {
                call()
            } catch (
                @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception, // Never logged.
            ) {
                // The next start arranges it.
            }
        }
}
