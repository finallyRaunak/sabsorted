package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.DateLabel
import com.itoolverse.sabsorted.ui.components.EmptyAction
import com.itoolverse.sabsorted.ui.components.EmptyState
import com.itoolverse.sabsorted.ui.components.PageDots
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The empty state, the date label and the page dots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class SmallSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(
        id: Int,
        vararg values: Any,
    ) = RuntimeEnvironment.getApplication().getString(id, *values)

    private var taps = 0

    private fun empty(
        action: EmptyAction?,
        text: String = "New messages will show up here, already sorted.",
    ) = compose.setContent {
        SabSortedTheme {
            EmptyState(R.drawable.ic_tag, "No messages yet", text, Modifier.fillMaxSize(), action)
        }
    }

    private val write = EmptyAction(R.drawable.ic_pencil, "Write a message", "test_empty_write") { taps++ }

    @Test
    fun `the empty state has a heading and a big enough button`() {
        empty(write)
        compose
            .onNodeWithText("No messages yet")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose
            .onNodeWithTag("test_empty_write")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertWidthIsAtLeast(Size.touch)
            .assertHeightIsAtLeast(Size.touch)
            .performClick()
        assertEquals(1, taps)
    }

    @Test
    fun `with no action there is no button`() {
        empty(null)
        compose.onNodeWithTag("test_empty_write").assertDoesNotExist()
    }

    @Test
    @Config(fontScale = 2f)
    fun `with large text the button can be scrolled to`() {
        empty(write, "Offers stay here, away from your other messages. ".repeat(8))
        compose.onNodeWithTag("test_empty_write").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the page dots are spoken as one thing`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    DateLabel("Yesterday")
                    PageDots(count = 3, on = 1)
                }
            }
        }
        compose.onNodeWithText("Yesterday").assertIsDisplayed()
        compose.onNodeWithContentDescription(text(R.string.component_page, 2, 3)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+hi")
    fun `the page dots are spoken in Hindi`() {
        compose.setContent { SabSortedTheme { PageDots(count = 3, on = 0) } }
        compose.onNodeWithContentDescription(text(R.string.component_page, 1, 3)).assertExists()
    }
}
