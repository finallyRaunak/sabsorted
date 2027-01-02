package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ChoiceChip
import com.itoolverse.sabsorted.ui.components.FilledButton
import com.itoolverse.sabsorted.ui.components.IconOnlyButton
import com.itoolverse.sabsorted.ui.components.QuickReplyChip
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Buttons and chips. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class ButtonSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var taps = 0

    @Test
    fun `each button is one stop, big enough, and answers`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    FilledButton("Go", { taps++ }, testTag = "filled", icon = R.drawable.ic_refresh_cw)
                    TextOnlyButton("No", { taps++ }, testTag = "text")
                    IconOnlyButton(R.drawable.ic_arrow_left, "Back", { taps++ }, testTag = "icon")
                }
            }
        }
        listOf("filled", "text", "icon").forEach {
            compose
                .onNodeWithTag(it)
                .assertRole(Role.Button)
                .assertTouchSize()
                .performClick()
        }
        compose.onNodeWithTag("filled").assertTextEquals("Go")
        compose.onNodeWithTag("icon").assertContentDescriptionEquals("Back")
        assertEquals(3, taps)
    }

    @Test
    fun `buttons that are off are announced as off`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    FilledButton("Go", { taps++ }, testTag = "filled", enabled = false)
                    TextOnlyButton("No", { taps++ }, testTag = "text", enabled = false)
                    IconOnlyButton(R.drawable.ic_arrow_left, "Back", { taps++ }, testTag = "icon", enabled = false)
                }
            }
        }
        listOf("filled", "text", "icon").forEach {
            compose.onNodeWithTag(it).assertIsNotEnabled().performClick()
        }
        assertEquals(0, taps)
    }

    @Test
    fun `a chip says whether it is chosen`() {
        var chosen by mutableStateOf(false)
        compose.setContent {
            SabSortedTheme { ChoiceChip("Money", chosen, { chosen = !chosen }, testTag = "chip") }
        }
        compose
            .onNodeWithTag("chip")
            .assertTouchSize()
            .assertIsNotSelected()
            .assertTextEquals("Money")
            .performClick()
        compose.onNodeWithTag("chip").assertIsSelected()
    }

    @Test
    fun `a chip for one choice of several is a radio button`() {
        compose.setContent {
            SabSortedTheme {
                ChoiceChip("Money", true, {}, testTag = "chip", role = Role.RadioButton)
            }
        }
        compose.onNodeWithTag("chip").assertRole(Role.RadioButton).assertIsSelected()
    }

    @Test
    fun `a quick reply is a button`() {
        compose.setContent { SabSortedTheme { QuickReplyChip("Okay", { taps++ }, testTag = "reply") } }
        compose
            .onNodeWithTag("reply")
            .assertRole(Role.Button)
            .assertTouchSize()
            .performClick()
        assertEquals(1, taps)
    }
}
