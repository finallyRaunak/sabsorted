// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.app.Application
import androidx.compose.runtime.Composable
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

/** Every value the device would decide is passed in, so the images do not depend on where they are made. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class LabScreensScreenshotTest {
    private val machineTimeZone = TimeZone.getDefault()

    @Before
    fun pinTimeZone() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))

    @After
    fun restoreTimeZone() = TimeZone.setDefault(machineTimeZone)

    @Test
    fun homeLight() = capture("lab-home-light") { Home() }

    @Test
    @Config(qualifiers = "+night")
    fun homeDark() = capture("lab-home-dark") { Home() }

    @Test
    fun logLight() = capture("lab-log-light") { Log() }

    @Test
    @Config(qualifiers = "+night")
    fun logDark() = capture("lab-log-dark") { Log() }

    private val records =
        listOf(
            record(1, LabArea.RECEIVE, LabStep.RECEIVED, 0),
            record(2, LabArea.RECEIVE, LabStep.SAVED, 41),
            record(3, LabArea.RECEIVE, LabStep.ALERTED, 41),
            record(4, LabArea.ROLE, LabStep.KILLED, 0),
            record(5, LabArea.PROBE, LabStep.RESULT, 0),
        )

    private fun record(
        second: Long,
        area: LabArea,
        step: LabStep,
        id: Long,
    ) = LabRecord(second, NEW_YEAR_2026_UTC + second * 1000, 4321, area, step, id, 50)

    @Composable
    private fun Home() {
        LabHomeScreen(
            LabHomeState(
                isEmulator = true,
                roleHeld = false,
                permissionsGranted = 3,
                permissionsTotal = 13,
                simCount = 1,
                lastResult = records.last(),
            ),
        )
    }

    @Composable
    private fun Log() = LabLogScreen(logPage(records, page = 0))

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) = captureRoboImage("$name.png", RoborazziOptions(compareOptions = compare)) { SabSortedTheme { content() } }

    private val compare = RoborazziOptions.CompareOptions(changeThreshold = 0.0001f)

    private companion object {
        const val NEW_YEAR_2026_UTC = 1_767_225_600_000
    }
}
