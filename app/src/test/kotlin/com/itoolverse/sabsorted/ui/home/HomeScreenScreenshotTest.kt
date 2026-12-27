// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.ui.home

import android.app.Application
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

/**
 * The pattern for a screenshot test. It runs only under a Roborazzi task.
 *
 * The device is fixed here (a 411 x 891 dp phone at 420 dpi) so that images do not depend on defaults,
 * and the plain [Application] keeps the app's own startup work out of the picture.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class HomeScreenScreenshotTest {
    private val machineTimeZone = TimeZone.getDefault()

    // Screens that show dates must look the same wherever the images are made.
    @Before
    fun pinTimeZone() = TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))

    @After
    fun restoreTimeZone() = TimeZone.setDefault(machineTimeZone)

    @Test
    fun light() = capture("home-light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = capture("home-dark")

    @Test
    @Config(qualifiers = "+hi")
    fun hindiLight() = capture("home-hindi-light")

    @Test
    @Config(qualifiers = "+hi-night", fontScale = 2f)
    fun hindiLargeTextDark() = capture("home-hindi-large-text-dark")

    private fun capture(name: String) {
        captureRoboImage("$name.png", roborazziOptions) {
            SabSortedTheme {
                HomeScreen()
            }
        }
    }

    private val roborazziOptions =
        RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(changeThreshold = CHANGE_THRESHOLD),
        )

    private companion object {
        // Share of pixels that may differ (about 250 here). The aim is that images recorded on one operating
        // system pass on another despite small differences at text edges. An added letter or a changed text
        // colour still fails; something as small as a full stop does not.
        const val CHANGE_THRESHOLD = 0.0001f
    }
}
