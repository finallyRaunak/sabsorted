// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkRequest
import com.itoolverse.sabsorted.data.repository.ImportController
import java.util.concurrent.TimeUnit

internal const val IMPORT_WORK = "first-import"

/** The few things asked of WorkManager. */
interface UniqueWork {
    fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    )

    fun cancel(name: String)
}

/** [manager] is asked for only when used, so that WorkManager starts no earlier. */
class ManagedWork(
    private val manager: () -> WorkManager,
) : UniqueWork {
    override fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        manager().enqueueUniqueWork(name, policy, request)
    }

    override fun cancel(name: String) {
        manager().cancelUniqueWork(name)
    }
}

class WorkImportController(
    private val work: UniqueWork,
) : ImportController {
    override fun start() = work.enqueue(IMPORT_WORK, ExistingWorkPolicy.KEEP, request(batteryNotLow = true))

    // Replaces a run that waits for the battery. One that is running ends between two pages or rolls back.
    override fun resumeNow() = work.enqueue(IMPORT_WORK, ExistingWorkPolicy.REPLACE, request(batteryNotLow = false))

    override fun stop() = work.cancel(IMPORT_WORK)

    private fun request(batteryNotLow: Boolean): OneTimeWorkRequest =
        OneTimeWorkRequest
            .Builder(ImportWorker::class.java)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(batteryNotLow).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()
}
