package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.BarItem
import com.itoolverse.sabsorted.ui.components.BottomBar
import com.itoolverse.sabsorted.ui.components.SelectionBar
import com.itoolverse.sabsorted.ui.theme.NAV_TEXT_MAX_SCALE
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two bars: what is spoken, how big the targets are, and that labels fit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class BarSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val labels = listOf("All", "People", "Money", "Orders", "More")
    private val tabs =
        listOf(
            R.string.lab_gallery_tab_all,
            R.string.lab_gallery_tab_people,
            R.string.lab_gallery_tab_money,
            R.string.lab_gallery_tab_orders,
            R.string.lab_gallery_tab_more,
        )
    private val actions =
        listOf(
            R.string.lab_gallery_act_read,
            R.string.lab_gallery_act_archive,
            R.string.lab_gallery_act_pin,
            R.string.lab_gallery_act_delete,
            R.string.lab_gallery_act_more,
        )
    private val tapped = mutableListOf<Int>()

    private fun items(names: List<String>) =
        names.mapIndexed { index, name -> BarItem(R.drawable.ic_inbox, name, "bar_item_$index") }

    private fun item(index: Int) = compose.onNodeWithTag("bar_item_$index")

    @Test
    fun `tabs say their name, the open one is selected and all are big enough`() {
        compose.setContent { SabSortedTheme { BottomBar(items(labels), 0, { tapped += it }) } }
        labels.forEachIndexed { index, label ->
            item(index)
                .assertTextEquals(label)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assertHasClickAction()
                .assertWidthIsAtLeast(Size.touch)
                .assertHeightIsAtLeast(Size.touch)
        }
        item(0).assertIsSelected()
        item(1).assertIsNotSelected()
        item(0).performClick()
        item(4).performClick()
        assertEquals("the open tab can be tapped again", listOf(0, 4), tapped)
    }

    @Test
    fun `actions on a selection are buttons and none is selected`() {
        compose.setContent { SabSortedTheme { SelectionBar(items(labels), { tapped += it }) } }
        labels.indices.forEach {
            item(it)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                .assertWidthIsAtLeast(Size.touch)
                .assertHeightIsAtLeast(Size.touch)
        }
        item(3).performClick()
        assertEquals(listOf(3), tapped)
    }

    @Test
    @Config(qualifiers = "+hi", fontScale = 2f)
    fun `labels fit in Hindi with the largest text`() = assertBothFit()

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `labels fit on a narrow screen`() = assertBothFit()

    @Test
    @Config(qualifiers = "hi-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `labels fit on a narrow screen in Hindi`() = assertBothFit()

    private fun assertBothFit() {
        val tabNames = mutableListOf<String>()
        val actionNames = mutableListOf<String>()
        var selecting by mutableStateOf(false)
        compose.setContent {
            val read = (if (selecting) actions else tabs).map { stringResource(it) }
            (if (selecting) actionNames else tabNames).apply {
                clear()
                addAll(read)
            }
            SabSortedTheme {
                if (selecting) SelectionBar(items(read), {}) else BottomBar(items(read), 4, {})
            }
        }
        compose.waitForIdle()
        assertAllFit(tabNames)
        selecting = true
        compose.waitForIdle()
        assertAllFit(actionNames)
    }

    // Not hasVisualOverflow: the layout handed to tests is as wide as the room, and a Text only as wide as its
    // words, so it is true for every short label.
    private fun assertAllFit(names: List<String>) =
        names.forEach { name ->
            val layouts = mutableListOf<TextLayoutResult>()
            val node = compose.onNodeWithText(name, useUnmergedTree = true).fetchSemanticsNode()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val layout = layouts.single()
            val needed = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue("$name needs more than its fifth of the bar", needed <= layout.layoutInput.constraints.maxWidth)
            assertEquals("$name takes one line", 1, layout.lineCount)
            assertFalse("$name ends in an ellipsis", layout.isLineEllipsized(0))
            assertFalse("$name is cut at the bottom", layout.didOverflowHeight)
            assertEquals(NAV_TEXT_MAX_SCALE, layout.layoutInput.density.fontScale, 0f)
        }
}
