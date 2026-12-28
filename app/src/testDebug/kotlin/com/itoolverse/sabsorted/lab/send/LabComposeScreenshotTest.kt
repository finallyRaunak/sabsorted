// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import android.app.Application
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class LabComposeScreenshotTest {
    @Test
    fun undoLight() = capture("lab-compose-undo-light", UNDO)

    @Test
    @Config(qualifiers = "+night")
    fun undoDark() = capture("lab-compose-undo-dark", UNDO)

    @Test
    fun writingLight() = capture("lab-compose-writing-light", WRITING)

    @Test
    @Config(qualifiers = "+night")
    fun writingDark() = capture("lab-compose-writing-dark", WRITING)

    private fun capture(
        name: String,
        state: ComposeState,
    ) = captureRoboImage("$name.png", RoborazziOptions(compareOptions = compare)) {
        SabSortedTheme { LabComposeScreen(state) }
    }

    private val compare = RoborazziOptions.CompareOptions(changeThreshold = 0.0001f)

    private companion object {
        val UNDO = ComposeState(true, NUMBER, "", SendState.UNDO_WAIT, canUndo = true, undoSeconds = 5)
        val WRITING = ComposeState(true, NUMBER, "Made-up test message.", SendState.UNKNOWN, undoSeconds = 0)
    }
}
