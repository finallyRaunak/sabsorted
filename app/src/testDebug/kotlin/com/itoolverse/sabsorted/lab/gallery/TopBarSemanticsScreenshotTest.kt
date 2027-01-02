package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.BackTopBar
import com.itoolverse.sabsorted.ui.components.ChatTopBar
import com.itoolverse.sabsorted.ui.components.MainTopBar
import com.itoolverse.sabsorted.ui.components.SelectTopBar
import com.itoolverse.sabsorted.ui.components.TopBarAction
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a screen reader gets from the top bars. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class TopBarSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(
        id: Int,
        vararg values: Any,
    ) = RuntimeEnvironment.getApplication().getString(id, *values)

    private val none = WindowInsets(0, 0, 0, 0)
    private val taps = mutableListOf<String>()
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    private fun selected(count: Int) =
        RuntimeEnvironment.getApplication().resources.getQuantityString(R.plurals.component_selected, count, count)

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun assertControl(
        tag: String,
        label: String,
    ) = node(tag)
        .assert(button)
        .assertContentDescriptionEquals(label)
        .assertHasClickAction()
        .assertWidthIsAtLeast(Size.touch)
        .assertHeightIsAtLeast(Size.touch)

    @Test
    fun `the title of a tab is a heading`() {
        compose.setContent { SabSortedTheme { MainTopBar("Messages", insets = none) } }
        compose.onNodeWithText("Messages").assert(heading)
    }

    @Test
    fun `a page has a back button and a heading`() {
        compose.setContent { SabSortedTheme { BackTopBar("Settings", { taps += "back" }, insets = none) } }
        compose.onNodeWithText("Settings").assert(heading)
        assertControl("component_top_bar_back", text(R.string.component_back)).performClick()
        assertEquals(listOf("back"), taps)
    }

    private fun showChat(
        name: String,
        about: String,
    ) = compose.setContent {
        SabSortedTheme {
            ChatTopBar(
                avatar = AvatarLook.Person(name),
                name = name,
                about = about,
                onBack = { taps += "back" },
                onSender = { taps += "sender" },
                insets = none,
            ) {
                TopBarAction(R.drawable.ic_phone, "Call", "test_call", { taps += "call" })
                TopBarAction(R.drawable.ic_ellipsis, "More options", "test_more", { taps += "more" })
            }
        }
    }

    @Test
    fun `the sender is one button that says it opens the details`() {
        showChat("Rohan Mehta", "Mobile")
        node("component_top_bar_sender")
            .assert(button)
            .assert(heading)
            .assertTextEquals("Rohan Mehta", "Mobile")
            .assertHeightIsAtLeast(Size.touch)
            .assert(
                SemanticsMatcher("opens the sender's details") {
                    it.config.getOrNull(SemanticsActions.OnClick)?.label == text(R.string.component_open_sender)
                },
            ).performClick()
        assertControl("component_top_bar_back", text(R.string.component_back)).performClick()
        assertControl("test_call", "Call").performClick()
        assertControl("test_more", "More options").performClick()
        assertEquals(listOf("sender", "back", "call", "more"), taps)
    }

    @Test
    fun `a long name and line about it each take one line with an ellipsis`() {
        val name = "Nila Bank ".repeat(6).trim()
        val about = "VM-NILABK-S ".repeat(6).trim()
        showChat(name, about)
        listOf(name, about).forEach {
            val layouts = mutableListOf<TextLayoutResult>()
            val text = compose.onNodeWithText(it, useUnmergedTree = true).fetchSemanticsNode()
            text.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            assertEquals(1, layouts.single().lineCount)
            assertTrue(layouts.single().isLineEllipsized(0))
        }
        assertControl("test_more", "More options")
    }

    // A text that ends in an ellipsis is clipped to its own box, so that box must hold the marks above and below.
    @Test
    fun `a name that ends in an ellipsis keeps the font's room for its marks`() {
        val name = "हूँ कूँ ".repeat(10).trim()
        showChat(name, "Mobile")
        val layouts = mutableListOf<TextLayoutResult>()
        val text = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
        text.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        assertTrue(layouts.single().isLineEllipsized(0))
        // 16 sp Plex Devanagari stands about 24.5 dp tall; the line in the design is 21.
        assertTrue("the box is ${layouts.single().size.height} px", layouts.single().size.height >= 48)
    }

    @Test
    fun `line breaks and runs of spaces in a name and the line about it are one space`() {
        showChat("\n Nila \n\n  Bank ", "VM-NILABK-S\r\n\u00A0sender")
        node("component_top_bar_sender").assertTextEquals("Nila Bank", "VM-NILABK-S sender")
    }

    @Test
    fun `the count of selected messages is a heading and announced politely`() {
        var count by mutableIntStateOf(1)
        compose.setContent { SabSortedTheme { SelectTopBar(count, { taps += "stop" }, insets = none) } }
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNodeWithText(selected(1)).assert(heading).assert(polite)
        count = 3
        compose.onNodeWithText(selected(3)).assert(polite)
        assertControl("component_select_bar_stop", text(R.string.component_stop_selecting)).performClick()
        assertEquals(listOf("stop"), taps)
    }

    @Test
    @Config(qualifiers = "+hi")
    fun `the count has Hindi words for one and for more`() {
        var count by mutableIntStateOf(1)
        compose.setContent { SabSortedTheme { SelectTopBar(count, {}, insets = none) } }
        assertTrue("the words are Hindi", selected(3).any { it in '\u0900'..'\u097F' })
        assertNotEquals("one and more differ", selected(1).drop(1), selected(3).drop(1))
        compose.onNodeWithText(selected(1)).assertExists()
        count = 3
        compose.onNodeWithText(selected(3)).assertExists()
    }
}
