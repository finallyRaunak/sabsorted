package com.itoolverse.sabsorted.messaging.send

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters

/** Implemented by the application: how a worker, which is made by WorkManager, gets what takes the results. */
interface ResultsSource {
    fun results(): ResultRecorder
}

// Without the role our own records are still settled; the store refuses its part, which is tried again later.
internal suspend fun endWaits(source: ResultsSource?): ListenableWorker.Result {
    if (source == null) return ListenableWorker.Result.failure()
    source.results().settle()
    return ListenableWorker.Result.success()
}

/** The one job that waits for results. Takes no input and gives no output. */
class ResultWaitWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = endWaits(applicationContext as? ResultsSource)
}
