package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.ChatTopBar
import com.itoolverse.sabsorted.ui.components.DateLabel
import com.itoolverse.sabsorted.ui.components.EmptyAction
import com.itoolverse.sabsorted.ui.components.EmptyState
import com.itoolverse.sabsorted.ui.components.SelectTopBar
import com.itoolverse.sabsorted.ui.components.TopBarAction
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The narrowest screen with text at a scale of 2, sized as the app sizes it: large sizes grow less. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "hi-w320dp-h640dp-xhdpi")
class NarrowLargeTextScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val none = WindowInsets(0, 0, 0, 0)

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) { SabSortedTheme { content() } }
        }

    private fun layoutOf(words: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode()
        node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        return layouts.single()
    }

    private fun assertWhole(words: String) {
        val layout = layoutOf(words)
        assertFalse("$words is cut at the bottom", layout.didOverflowHeight)
        assertFalse("$words ends in an ellipsis", layout.isLineEllipsized(layout.lineCount - 1))
        assertInside(words, compose.onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode())
    }

    // Where the node really is: boundsInRoot is cut to what can be seen, and so hides what is pushed out.
    private fun assertInside(
        what: String,
        node: SemanticsNode,
    ) {
        val bounds = Rect(node.positionInRoot, node.size.toSize())
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$what is pushed out: $bounds", bounds.left >= root.left && bounds.right <= root.right)
    }

    private fun assertControl(tag: String) {
        val node = compose.onNodeWithTag(tag)
        node.assertIsDisplayed().assertWidthIsAtLeast(Size.touch).assertHeightIsAtLeast(Size.touch)
        assertInside(tag, node.fetchSemanticsNode())
    }

    @Test
    fun `a chat with a long name keeps its buttons and shows the start of the name`() {
        val name = "Nila Bank ".repeat(6).trim()
        show {
            ChatTopBar(AvatarLook.Business(name), name, "VM-NILABK-S", {}, {}, insets = none) {
                TopBarAction(R.drawable.ic_phone, "Call", "test_call", {})
                TopBarAction(R.drawable.ic_ellipsis, "More options", "test_more", {})
            }
        }
        listOf("component_top_bar_back", "component_top_bar_sender", "test_call", "test_more").forEach(::assertControl)
        val layout = layoutOf(name)
        assertTrue(layout.isLineEllipsized(0))
        assertTrue("more than the dots are left", layout.getLineEnd(0, visibleEnd = true) >= 3)
    }

    @Test
    fun `the count of selected messages is whole`() {
        show { SelectTopBar(3, {}, insets = none) }
        assertWhole(RuntimeEnvironment.getApplication().resources.getQuantityString(R.plurals.component_selected, 3, 3))
        assertControl("component_select_bar_stop")
    }

    @Test
    fun `an empty state's words and button are whole`() {
        val title = text(R.string.lab_gallery_no_messages)
        val button = text(R.string.lab_gallery_write)
        show {
            EmptyState(
                R.drawable.ic_tag,
                title,
                text(R.string.lab_gallery_no_messages_text),
                Modifier.fillMaxSize(),
                EmptyAction(R.drawable.ic_pencil, button, "test_empty_write") {},
            )
        }
        assertWhole(title)
        compose.onNodeWithTag("test_empty_write").performScrollTo()
        assertControl("test_empty_write")
        assertWhole(button)
    }

    @Test
    fun `a long date is whole`() {
        val date = "बुधवार, 28 सितंबर 2026"
        show { DateLabel(date) }
        assertWhole(date)
    }
}
