// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import android.app.Application
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp

// The highest level Android has, so that nothing is logged.
private const val ASSERT = 7

@HiltAndroidApp
class SabSortedApplication :
    Application(),
    Configuration.Provider {
    // Read when WorkManager is first used. Its own log lines would name our jobs.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setMinimumLoggingLevel(ASSERT).build()
}
