package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.ui.components.CodeButton
import com.itoolverse.sabsorted.ui.components.MessageBubble
import com.itoolverse.sabsorted.ui.components.MessageLink
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val LINK = "https://shop.example/a-rather-long-path"
private const val PLAIN = "Your parcel is on the way"

// Longer than any long press timeout.
private const val HELD = 1_000L

/** What a finger on a bubble does: a tap works as ever, a hold only offers the message's options. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class BubbleGestureScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var holds = 0
    private var opened = 0
    private var copies = 0
    private val scroll = ScrollState(0)

    private fun show() =
        compose.setContent {
            SabSortedTheme {
                Column(Modifier.verticalScroll(scroll)) {
                    MessageBubble(
                        LINK,
                        "9:12",
                        mine = false,
                        links = listOf(MessageLink(0, LINK.length)),
                        onLink = { opened++ },
                        onLongClick = { holds++ },
                    )
                    MessageBubble(
                        PLAIN,
                        "9:40",
                        mine = false,
                        onLongClick = { holds++ },
                        below = { CodeButton("482915", false, { copies++ }) },
                    )
                    Spacer(Modifier.height(2000.dp))
                }
            }
        }

    private fun link() = compose.onNodeWithText(LINK, useUnmergedTree = true)

    private fun code() = compose.onNodeWithTag("component_code_button")

    private fun SemanticsNodeInteraction.hold() = performTouchInput { longClick(durationMillis = HELD) }

    private fun assertDid(
        held: Int,
        links: Int = 0,
        codes: Int = 0,
    ) {
        compose.waitForIdle()
        assertEquals("holds, links, copies", listOf(held, links, codes), listOf(holds, opened, copies))
    }

    @Test
    fun `holding a link offers the options and opens nothing`() {
        show()
        link().hold()
        assertDid(held = 1)
    }

    @Test
    fun `holding the code button offers the options and copies nothing`() {
        show()
        code().hold()
        assertDid(held = 1)
    }

    @Test
    fun `holding the text offers the options once`() {
        show()
        compose.onNodeWithText(PLAIN, useUnmergedTree = true).hold()
        assertDid(held = 1)
    }

    @Test
    fun `a tap on a link or a button still works`() {
        show()
        link().performTouchInput { click() }
        code().performTouchInput { click() }
        assertDid(held = 0, links = 1, codes = 1)
    }

    @Test
    fun `a drag that starts on a link scrolls, and does nothing else`() {
        show()
        link().performTouchInput { swipeUp(startY = centerY, endY = centerY - 600f) }
        assertDid(held = 0)
        assertTrue("scrolled ${scroll.value}", scroll.value > 0)
    }

    @Test
    fun `a slow drag that starts on a link is no hold`() {
        show()
        link().performTouchInput {
            down(center)
            moveBy(center.copy(x = 0f, y = -200f))
            advanceEventTime(HELD)
            up()
        }
        assertDid(held = 0)
    }

    @Test
    fun `a second finger during a hold opens nothing and offers nothing twice`() {
        show()
        link().performTouchInput {
            down(0, center)
            advanceEventTime(HELD)
            move()
            down(1, centerLeft.copy(x = 20f))
            up(1)
            up(0)
        }
        assertDid(held = 1)
    }

    @Test
    fun `a second finger put down before the hold does not get a tap after it`() {
        show()
        link().performTouchInput {
            down(0, center)
            down(1, centerLeft.copy(x = 20f))
            advanceEventTime(HELD)
            move()
            up(1)
            up(0)
        }
        assertDid(held = 1)
    }

    @Test
    fun `a screen reader gets one long press action for each bubble`() {
        show()
        compose
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick), useUnmergedTree = true)
            .assertCountEquals(2)
    }
}
