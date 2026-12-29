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

    /** Sorts again what was marked for it while the import ran. */
    suspend fun rebuild(): Rebuild
}

/** Below the ten minutes a worker is given, so that it ends between two pages. */
private const val RUN_MINUTES = 8L

/** What is left of them. */
private const val REBUILD_MS = 60_000L

/** Runs the first import. Takes no input and gives no output. */
class ImportWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val source = applicationContext as? ImportSource ?: return Result.failure()
        val from = System.nanoTime()
        val end = source.firstImport().run { System.nanoTime() - from > TimeUnit.MINUTES.toNanos(RUN_MINUTES) }
        // What it leaves is done when the app is opened.
        if (end == ImportEnd.FINISHED) withTimeoutOrNull(REBUILD_MS) { source.rebuild().run() }
        return resultOf(end)
    }
}

// Without access there is nothing to try again: the import is started anew when the app has it again.
internal fun resultOf(end: ImportEnd): ListenableWorker.Result =
    when (end) {
        ImportEnd.FINISHED, ImportEnd.NO_ACCESS -> ListenableWorker.Result.success()
        ImportEnd.PAUSED, ImportEnd.FAILED -> ListenableWorker.Result.retry()
    }
