// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pattern for a device test of a screen. It starts the real activity inside the real Hilt application.
 * Method names have no spaces: Android 8 cannot load such names.
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchShowsNameAndTagline() {
        compose.onNodeWithTag("home_name_text").assertIsDisplayed().assertTextEquals("SabSorted")

        // Read from resources, so the test passes on a device set to Hindi too.
        val tagline = compose.activity.getString(R.string.home_tagline)
        compose.onNodeWithTag("home_tagline_text").assertIsDisplayed().assertTextEquals(tagline)
    }
}
