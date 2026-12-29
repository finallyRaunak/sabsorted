// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.labLog
import java.util.concurrent.TimeUnit

private const val WORK_NAME = "lab_backup"
private const val COUNT = "count"
private const val ATTACHMENT_BYTES = "attachment_bytes"

internal const val DEFAULT_COUNT = 200
internal const val DEFAULT_ATTACHMENT_KIB = 300
internal const val BYTES_PER_KIB = 1024

/** Writes a new backup of made-up messages into the backup folder and checks it. */
internal fun backUp(
    context: Context,
    key: BackupKey,
    count: Int,
    attachmentBytes: Int,
    log: LabLog,
): BackupSummary {
    val version =
        context.packageManager
            .getPackageInfo(context.packageName, 0)
            .versionName
            .orEmpty()
    val content = MadeUpContent(count, attachmentBytes, System.currentTimeMillis())
    return runBackup(BackupFolder.create(context), key, version, content, log)
}

/** A backup with nobody there: the stored key, no passphrase, no screen. */
class LabBackupWorker(
    context: Context,
    parameters: WorkerParameters,
) : Worker(context, parameters) {
    override fun doWork(): Result {
        val log = labLog(applicationContext)
        val done =
            runCatching {
                val key = StoredKey(applicationContext).load() ?: throw NoStoredKey()
                val count = inputData.getInt(COUNT, DEFAULT_COUNT)
                val size = inputData.getInt(ATTACHMENT_BYTES, DEFAULT_ATTACHMENT_KIB * BYTES_PER_KIB)
                backUp(applicationContext, key, count, size, log)
            }.onFailure { logFailure(log, WAY_WRITE, it) }
        return if (done.isSuccess) Result.success() else Result.failure()
    }

    companion object {
        /**
         * Queues the run a day ahead, so that nothing starts it but `cmd jobscheduler run -f`.
         * Returns when the queue is on disk, so the process may be killed afterwards. The input holds
         * numbers only.
         */
        fun schedule(
            context: Context,
            count: Int,
            attachmentBytes: Int,
        ) {
            val request =
                OneTimeWorkRequestBuilder<LabBackupWorker>()
                    .setInitialDelay(1, TimeUnit.DAYS)
                    .setInputData(workDataOf(COUNT to count, ATTACHMENT_BYTES to attachmentBytes))
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
                .result
                .get()
        }
    }
}
