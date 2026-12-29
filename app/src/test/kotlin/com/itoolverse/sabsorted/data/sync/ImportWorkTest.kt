// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class Asked(
    val name: String,
    val policy: ExistingWorkPolicy,
    val request: OneTimeWorkRequest,
)

class ImportWorkTest {
    private val asked = mutableListOf<Asked>()
    private val cancelled = mutableListOf<String>()
    private val controller =
        WorkImportController(
            object : UniqueWork {
                override fun enqueue(
                    name: String,
                    policy: ExistingWorkPolicy,
                    request: OneTimeWorkRequest,
                ) {
                    asked += Asked(name, policy, request)
                }

                override fun cancel(name: String) {
                    cancelled += name
                }
            },
        )

    @Test
    fun `a start joins the import there is and waits for the battery`() {
        controller.start()

        val one = asked.single()
        assertEquals(ExistingWorkPolicy.KEEP, one.policy)
        assertTrue(
            one.request.workSpec.constraints
                .requiresBatteryNotLow(),
        )
        assertEquals(ImportWorker::class.java.name, one.request.workSpec.workerClassName)
        assertEquals(0, one.request.workSpec.input.keyValueMap.size)
    }

    @Test
    fun `resume now replaces the waiting run with one that has no battery condition`() {
        controller.resumeNow()

        val one = asked.single()
        assertEquals(ExistingWorkPolicy.REPLACE, one.policy)
        assertFalse(
            one.request.workSpec.constraints
                .requiresBatteryNotLow(),
        )
        assertEquals(IMPORT_WORK, one.name)
    }

    @Test
    fun `stop cancels the unique work`() {
        controller.stop()

        assertEquals(listOf(IMPORT_WORK), cancelled)
    }

    @Test
    fun `a run that did not finish is run again, one without access is not`() {
        assertEquals(ListenableWorker.Result.retry(), resultOf(ImportEnd.PAUSED))
        assertEquals(ListenableWorker.Result.retry(), resultOf(ImportEnd.FAILED))
        assertEquals(ListenableWorker.Result.success(), resultOf(ImportEnd.FINISHED))
        assertEquals(ListenableWorker.Result.success(), resultOf(ImportEnd.NO_ACCESS))
    }
}
