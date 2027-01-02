package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CategoryRow
import com.itoolverse.sabsorted.ui.components.CheckRow
import com.itoolverse.sabsorted.ui.components.ColourSwatches
import com.itoolverse.sabsorted.ui.components.RadioRow
import com.itoolverse.sabsorted.ui.components.SettingsRow
import com.itoolverse.sabsorted.ui.components.StatusRow
import com.itoolverse.sabsorted.ui.components.SwitchRow
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.ThemeColour
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Switches, checkboxes, radios, settings rows, category rows and colour swatches. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class ChoiceSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var taps = 0

    private fun clickable() = compose.onAllNodes(hasClickAction(), useUnmergedTree = false).fetchSemanticsNodes().size

    private fun actions(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.CustomActions)
            .orEmpty()

    @Test
    fun `the whole row switches, checks or chooses`() {
        var on by mutableStateOf(false)
        var ticked by mutableStateOf(false)
        var picked by mutableStateOf(false)
        compose.setContent {
            SabSortedTheme {
                Column {
                    SwitchRow("Hide codes", on, { on = it }, icon = R.drawable.ic_eye_off, testTag = "switch")
                    CheckRow("Also move", ticked, { ticked = it }, testTag = "check")
                    RadioRow("Light", picked, { picked = true }, testTag = "radio")
                }
            }
        }
        compose
            .onNodeWithTag("switch")
            .assertRole(Role.Switch)
            .assertTouchSize()
            .assertIsOff()
            .performClick()
        compose.onNodeWithTag("switch").assertIsOn().assertTextEquals("Hide codes")
        compose
            .onNodeWithTag("check")
            .assertRole(Role.Checkbox)
            .assertTouchSize()
            .assertIsOff()
            .performClick()
        compose.onNodeWithTag("check").assertIsOn()
        compose
            .onNodeWithTag("radio")
            .assertRole(Role.RadioButton)
            .assertTouchSize()
            .assertIsNotSelected()
        compose.onNodeWithTag("radio").performClick()
        compose.onNodeWithTag("radio").assertIsSelected()
        assertEquals("one stop a row", 3, clickable())
    }

    @Test
    fun `rows that are off are announced as off`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    SwitchRow("Lock", false, { taps++ }, note = "Lock first", enabled = false, testTag = "switch")
                    CheckRow("Also move", false, { taps++ }, enabled = false, testTag = "check")
                    RadioRow("Light", false, { taps++ }, enabled = false, testTag = "radio")
                    SettingsRow("Delete after", onClick = { taps++ }, enabled = false, testTag = "row")
                }
            }
        }
        listOf("switch", "check", "radio", "row").forEach {
            compose.onNodeWithTag(it).assertIsNotEnabled().performClick()
        }
        compose.onNodeWithTag("switch").assertTextEquals("Lock", "Lock first")
        assertEquals(0, taps)
    }

    @Test
    fun `a switched off row that cannot be tapped is announced as off`() {
        compose.setContent { SabSortedTheme { SettingsRow("Delete after", enabled = false, testTag = "row") } }
        compose.onNodeWithTag("row").assertIsNotEnabled()
    }

    @Test
    fun `a settings row is one button and a status row is none`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    SettingsRow(
                        "App lock",
                        note = "Off",
                        icon = R.drawable.ic_lock,
                        onClick = { taps++ },
                        testTag = "row",
                    )
                    StatusRow("Your SMS app", "Messages arrive here", R.drawable.ic_circle_check, testTag = "status")
                }
            }
        }
        compose
            .onNodeWithTag("row")
            .assertRole(Role.Button)
            .assertTouchSize()
            .assertTextEquals("App lock", "Off")
        compose.onNodeWithTag("row").performClick()
        compose.onNodeWithTag("status").assertTextEquals("Your SMS app", "Messages arrive here")
        assertEquals(1, taps)
        assertEquals(1, clickable())
    }

    @Test
    fun `a category row switches and moves by actions`() {
        var shown by mutableStateOf(true)
        val moved = mutableListOf<String>()
        compose.setContent {
            SabSortedTheme {
                Column {
                    CategoryRow(
                        "People",
                        R.drawable.ic_users,
                        shown,
                        { shown = it },
                        onMoveDown = { moved += "down" },
                        testTag = "first",
                    )
                    CategoryRow(
                        "Money",
                        R.drawable.ic_indian_rupee,
                        true,
                        {},
                        onMoveUp = { moved += "up" },
                        onMoveDown = { moved += "down2" },
                        testTag = "middle",
                    )
                    CategoryRow("Offers", R.drawable.ic_tag, false, {}, onMoveUp = { moved += "up2" }, testTag = "last")
                }
            }
        }
        val up = words(R.string.component_move_up)
        val down = words(R.string.component_move_down)
        assertEquals(listOf(down), actions("first").map { it.label })
        assertEquals(listOf(up, down), actions("middle").map { it.label })
        assertEquals(listOf(up), actions("last").map { it.label })
        compose.runOnIdle { actions("middle").forEach { it.action() } }
        assertEquals(listOf("up", "down2"), moved)
        compose
            .onNodeWithTag("first")
            .assertRole(Role.Switch)
            .assertTouchSize()
            .assertIsOn()
            .performClick()
        compose.onNodeWithTag("first").assertIsOff()
        assertEquals("the handle is not a stop", 3, clickable())
    }

    @Test
    fun `the row that always shows has no switch, handle or moves`() {
        compose.setContent {
            SabSortedTheme {
                CategoryRow("All", R.drawable.ic_inbox, true, null, onMoveDown = {}, testTag = "all")
            }
        }
        assertEquals(0, actions("all").size)
        assertEquals(0, clickable())
        compose.onNodeWithTag("all").assertTextEquals("All")
        compose.onAllNodesWithTag("component_category_handle", useUnmergedTree = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
    }

    @Test
    fun `one colour is chosen, and each is named`() {
        var chosen by mutableStateOf(ThemeColour.BLUE)
        compose.setContent { SabSortedTheme { ColourSwatches(chosen, { chosen = it }) } }
        compose
            .onNodeWithTag("component_swatch_blue")
            .assertRole(Role.RadioButton)
            .assertTouchSize()
            .assertIsSelected()
            .assertTextEquals(words(R.string.component_colour_blue))
        compose.onNodeWithTag("component_swatch_rose").assertIsNotSelected().performClick()
        compose.onNodeWithTag("component_swatch_rose").assertIsSelected()
        compose.onNodeWithTag("component_swatch_blue").assertIsNotSelected()
    }
}
