// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.repository.ImportProgress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ImportProgressTest {
    @get:Rule val world = KeeperWorld(pageSize = 3)

    private suspend fun progress() = world.import.progress.first()

    @Test
    fun theImportReportsItselfRunningWithNumbersThatNeverGoBackAndThenFinished() =
        runBlocking {
            (1L..8L).forEach { world.message(it) }
            val seen = mutableListOf<ImportProgress>()
            world.beforeSort = { seen += progress() }
            var pages = 0

            assertEquals(ImportEnd.PAUSED, world.import.run { pages++ == 1 })
            seen += progress()
            // A new process goes on from where the last one stopped.
            world.restart()
            seen += progress()
            assertEquals(ImportEnd.FINISHED, world.import.run())
            seen += progress()

            fun running(done: Int) = ImportProgress.Running(done, 8)
            val paused = ImportProgress.Paused(3, 8)
            val expected =
                List(3) { running(0) } + paused + paused + List(3) { running(3) } + List(2) { running(6) } +
                    ImportProgress.Finished
            assertEquals(expected, seen)
        }
}
