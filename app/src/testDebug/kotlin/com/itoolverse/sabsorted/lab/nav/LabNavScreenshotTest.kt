// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import android.app.Application
import androidx.compose.runtime.Composable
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
class LabNavScreenshotTest {
    @Test
    fun listLight() = capture("lab-nav-list-light") { ListScreen() }

    @Test
    @Config(qualifiers = "+night")
    fun listDark() = capture("lab-nav-list-dark") { ListScreen() }

    @Test
    fun chatLight() = capture("lab-nav-chat-light") { ChatScreen() }

    @Test
    @Config(qualifiers = "+night")
    fun chatDark() = capture("lab-nav-chat-dark") { ChatScreen() }

    @Test
    fun messageLight() = capture("lab-nav-message-light") { MessageScreen() }

    @Test
    @Config(qualifiers = "+night")
    fun messageDark() = capture("lab-nav-message-dark") { MessageScreen() }

    @Composable
    private fun ListScreen() =
        LabNavListScreen(LabListState(model = 1, recents = LabRecents(secure = true), canHidePicture = true))

    @Composable
    private fun ChatScreen() = LabNavChatScreen(LabChatState(chatId = 3, model = 2, typedHere = 6, draft = "Made u"))

    @Composable
    private fun MessageScreen() = LabNavMessageScreen(chatId = 3, messageId = 2, model = 3)

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) = captureRoboImage("$name.png", RoborazziOptions(compareOptions = compare)) { SabSortedTheme { content() } }

    private val compare = RoborazziOptions.CompareOptions(changeThreshold = 0.0001f)
}
