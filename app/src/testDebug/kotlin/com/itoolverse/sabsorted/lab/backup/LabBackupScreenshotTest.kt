// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.app.Application
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabRecord
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

private const val NEW_YEAR_2026_UTC = 1_767_225_600_000

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class LabBackupScreenshotTest {
    private val machineTimeZone = TimeZone.getDefault()

    @Before
    fun pinTimeZone() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))

    @After
    fun restoreTimeZone() = TimeZone.setDefault(machineTimeZone)

    @Test
    fun light() = capture("lab-restore-light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = capture("lab-restore-dark")

    private fun record(
        step: LabStep,
        id: Long,
        value: Long,
    ) = LabRecord(1, NEW_YEAR_2026_UTC, 4321, LabArea.BACKUP, step, id, value)

    private fun capture(name: String) {
        val state =
            LabRestoreState(
                passphrase = "made up passphrase",
                records = listOf(record(LabStep.FOUND, 3, 2), record(LabStep.OPENED, 201, 1_234_567_890)),
            )
        val options = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.0001f))
        captureRoboImage("$name.png", options) { SabSortedTheme { LabRestoreScreen(state) } }
    }
}
