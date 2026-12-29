// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Implemented by the application: how a worker, which is made by WorkManager, gets the import. */
interface ImportSource {
    suspend fun firstImport(): FirstImport

    /** Takes in what changed while the import ran, and sorts again what was marked meanwhile. */
    suspend fun sync(): MessageSync
}

/** Below the ten minutes a worker is given, so that it ends between two pages. */
private const val RUN_MINUTES = 8L

/** What is left of them. */
private const val AFTER_MS = 60_000L

internal suspend fun importAndKeepUp(
    source: ImportSource,
    shouldStop: () -> Boolean,
): ImportEnd {
    val end = source.firstImport().run(shouldStop)
    // Changes made while the import ran, also those of a time without access. What is left is done when the
    // app is opened.
    if (end == ImportEnd.FINISHED) withTimeoutOrNull(AFTER_MS) { source.sync().onStoreChanged() }
    return end
}

/** Runs the first import. Takes no input and gives no output. */
class ImportWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = applicationContext as? ImportSource ?: return Result.failure()
        val from = System.nanoTime()
        val end = importAndKeepUp(source) { System.nanoTime() - from > TimeUnit.MINUTES.toNanos(RUN_MINUTES) }
        return resultOf(end)
    }
}

// Without access there is nothing to try again: the import is started anew when the app has it again.
internal fun resultOf(end: ImportEnd): ListenableWorker.Result =
    when (end) {
        ImportEnd.FINISHED, ImportEnd.NO_ACCESS -> ListenableWorker.Result.success()
        ImportEnd.PAUSED, ImportEnd.FAILED -> ListenableWorker.Result.retry()
    }
