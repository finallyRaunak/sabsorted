package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.CodeButton
import com.itoolverse.sabsorted.ui.components.MessageRow
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a screen reader gets from a message row and its Copy button. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class RowSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var rowTaps = 0
    private var copyTaps = 0
    private var copied by mutableStateOf(false)

    private fun show(selected: Boolean = false) =
        compose.setContent {
            SabSortedTheme {
                MessageRow(
                    avatar = AvatarLook.Business("Kartly"),
                    name = "Kartly",
                    snippet = "Login code, valid for 10 minutes",
                    time = "9:40",
                    onClick = { rowTaps++ },
                    onLongClick = {},
                    unread = true,
                    muted = true,
                    pinned = true,
                    selected = selected,
                    below = { CodeButton("482915", copied, { copyTaps++ }) },
                )
            }
        }

    private fun row() = compose.onNodeWithTag("component_message_row")

    private fun copy() = compose.onNodeWithTag("component_code_button")

    private fun texts(tag: String): List<String> {
        val config = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        val spoken = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        return spoken + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    }

    @Test
    fun `the row is one stop that says the name, unread, muted, pinned, time and snippet`() {
        show()
        val said = texts("component_message_row")
        assertTrue(said.toString(), "Kartly, Unread, Muted, Pinned" in said)
        assertTrue(said.toString(), "9:40" in said)
        assertTrue(said.toString(), "Login code, valid for 10 minutes" in said)
        assertTrue("the code belongs to its button", said.none { "482" in it || "4 8 2" in it })
    }

    @Test
    fun `the row and the Copy button are two stops, each with its own tap`() {
        show()
        compose.onAllNodes(hasClickAction()).assertCountEquals(2)
        copy().performClick()
        assertEquals(1, copyTaps)
        assertEquals(0, rowTaps)
        row().performClick()
        assertEquals(1, rowTaps)
    }

    @Test
    fun `long press says what it does`() {
        show()
        val action = row().fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals("Select", action.label)
    }

    @Test
    fun `a selected row says so, and that a long press takes it out`() {
        show(selected = true)
        row().assertIsSelected()
        assertEquals("Deselect", row().fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
    }

    @Test
    fun `every tap target is at least the touch size and has words`() {
        show()
        listOf(row(), copy()).forEach {
            it.assertHasClickAction().assertWidthIsAtLeast(Size.touch).assertHeightIsAtLeast(Size.touch)
        }
        assertTrue(texts("component_message_row").isNotEmpty())
        assertTrue(texts("component_code_button").isNotEmpty())
    }

    @Test
    fun `the code is spoken digit by digit, and Copied is announced politely`() {
        show()
        copy()
            .assertContentDescriptionEquals("Copy code 4 8 2 9 1 5")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        copied = true
        copy()
            .assertContentDescriptionEquals("Copied")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
