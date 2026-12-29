// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import android.app.Application
import androidx.work.Configuration
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.ImportSource
import com.itoolverse.sabsorted.data.sync.MessageSync
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

// The highest level Android has, so that nothing is logged.
private const val ASSERT = 7

@HiltAndroidApp
class SabSortedApplication :
    Application(),
    Configuration.Provider,
    ImportSource {
    // Not made before they are used: a process that starts for a message needs neither.
    @Inject lateinit var importer: Lazy<FirstImport>

    @Inject lateinit var keeping: Lazy<MessageSync>

    override suspend fun firstImport(): FirstImport = importer.get()

    override suspend fun sync(): MessageSync = keeping.get()

    // Read when WorkManager is first used. Its own log lines would name our jobs.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(ASSERT).build()
}
