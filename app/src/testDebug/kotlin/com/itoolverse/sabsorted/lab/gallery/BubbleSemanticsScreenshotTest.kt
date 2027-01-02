package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import android.content.Context
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CodeButton
import com.itoolverse.sabsorted.ui.components.MessageBubble
import com.itoolverse.sabsorted.ui.components.MessageLink
import com.itoolverse.sabsorted.ui.components.SendState
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val BUBBLE = "component_message_bubble"

/** What a screen reader and a finger get from a message bubble. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class BubbleSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun words(
        id: Int,
        vararg with: Any,
    ) = context.getString(id, *with)

    private fun said(): List<String> {
        val config = compose.onNodeWithTag(BUBBLE).fetchSemanticsNode().config
        val spoken = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        return spoken + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    }

    @Test
    fun `a bubble is one stop, who then text then time and SIM then state`() {
        compose.setContent {
            SabSortedTheme {
                MessageBubble("Great, 7 pm?", "8:57", mine = true, sim = 2, state = SendState.SENT)
            }
        }
        assertEquals(
            listOf(words(R.string.component_you), "Great, 7 pm?", words(R.string.component_time_sim, "8:57", 2)),
            said().take(3),
        )
        assertEquals(words(R.string.component_sent), said().last())
    }

    @Test
    fun `an incoming message says who sent it`() {
        compose.setContent { SabSortedTheme { MessageBubble("Hello", "8:55", mine = false, sender = "Asha") } }
        assertEquals(listOf("Asha", "Hello", "8:55"), said())
    }

    @Test
    fun `the code button in a bubble is a stop of its own`() {
        var copies = 0
        compose.setContent {
            SabSortedTheme {
                MessageBubble("482915 is your code", "9:40", mine = false, below = {
                    CodeButton("482915", false, { copies++ })
                })
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(1)
        compose.onNodeWithTag("component_code_button").performClick()
        assertEquals(1, copies)
        assertTrue(said().toString(), said().none { "4 8 2" in it })
    }

    @Test
    fun `the whole text is shown, with its line breaks`() {
        val text = "Dear customer,\n\n" + "a long line that wraps ".repeat(30) + "\nend"
        compose.setContent { SabSortedTheme { MessageBubble(text, "9:12", mine = false) } }
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val layout = layouts.single()
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        assertTrue((0 until layout.lineCount).none(layout::isLineEllipsized))
        assertTrue(!layout.didOverflowHeight)
    }

    @Test
    fun `a message with nothing in it says so`() {
        compose.setContent { SabSortedTheme { MessageBubble(" \n", "9:12", mine = false, sender = "Asha") } }
        assertTrue(said().toString(), words(R.string.component_message_empty) in said())
    }

    @Test
    fun `holding a bubble offers its options`() {
        var holds = 0
        compose.setContent {
            SabSortedTheme { MessageBubble("Hello", "8:55", mine = false, onLongClick = { holds++ }) }
        }
        val bubble = compose.onNodeWithTag(BUBBLE)
        val action = bubble.fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals(words(R.string.component_message_options), action.label)
        bubble.performTouchInput { longClick() }
        assertEquals(1, holds)
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun `a dangerous link is struck through, cannot be tapped, and is said to be switched off`() {
        val text = "Update: nila-bank.example/update"
        var taps = 0
        compose.setContent {
            SabSortedTheme {
                MessageBubble(
                    text,
                    "7:15",
                    mine = false,
                    links = listOf(MessageLink(8, text.length, off = true)),
                    onLink = { taps++ },
                )
            }
        }
        val shown = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val string = shown.config[SemanticsProperties.Text].single()
        assertTrue(string.getLinkAnnotations(0, text.length).isEmpty())
        val struck = string.spanStyles.single { it.item.textDecoration == TextDecoration.LineThrough }
        assertEquals(8 to text.length, struck.start to struck.end)
        val off = words(R.string.component_link_off)
        assertTrue(said().toString(), said().any { it == "Update: $off nila-bank.example/update" })
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText(text, useUnmergedTree = true).performTouchInput { click() }
        assertEquals(0, taps)
    }

    @Test
    fun `a link that works is a link`() {
        val text = "See shop.example"
        compose.setContent {
            SabSortedTheme {
                MessageBubble(text, "7:15", mine = false, links = listOf(MessageLink(4, text.length)))
            }
        }
        val string =
            compose
                .onNodeWithText(text, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .single()
        assertTrue(string.getLinkAnnotations(0, text.length).single().item is LinkAnnotation.Clickable)
    }

    @Test
    fun `each state says no more than is known, and only its own button`() {
        var state by mutableStateOf(SendState.SENDING)
        compose.setContent {
            SabSortedTheme {
                MessageBubble("Hi", "9:36", mine = true, state = state, onRetry = {}, onSendAgain = {}, onUndo = {})
            }
        }
        val expected =
            mapOf(
                SendState.SENDING to (R.string.component_sending to "component_message_undo"),
                SendState.SENT to (R.string.component_sent to null),
                SendState.DELIVERED to (R.string.component_delivered to null),
                SendState.NOT_DELIVERED to (R.string.component_not_delivered to null),
                SendState.FAILED to (R.string.component_not_sent to "component_message_retry"),
                SendState.UNKNOWN to (R.string.component_not_sure to "component_message_send_again"),
            )
        val buttons = expected.values.mapNotNull { it.second }
        expected.forEach { (next, want) ->
            state = next
            compose.waitForIdle()
            assertEquals(words(want.first), said().last())
            assertEquals(next == SendState.DELIVERED, words(R.string.component_delivered) in said())
            buttons.forEach {
                compose
                    .onAllNodes(
                        androidx.compose.ui.test
                            .hasTestTag(it),
                    ).assertCountEquals(
                        if (it ==
                            want.second
                        ) {
                            1
                        } else {
                            0
                        },
                    )
            }
        }
    }

    @Test
    fun `each button under a message does its own work and no other`() {
        var state by mutableStateOf(SendState.SENDING)
        val ran = mutableListOf<String>()
        compose.setContent {
            SabSortedTheme {
                MessageBubble(
                    "Hi",
                    "9:36",
                    mine = true,
                    state = state,
                    onRetry = { ran += "retry" },
                    onSendAgain = { ran += "again" },
                    onUndo = { ran += "undo" },
                )
            }
        }
        listOf(
            Triple(SendState.SENDING, "component_message_undo", "undo"),
            Triple(SendState.FAILED, "component_message_retry", "retry"),
            Triple(SendState.UNKNOWN, "component_message_send_again", "again"),
        ).forEach { (next, button, event) ->
            ran.clear()
            state = next
            compose.waitForIdle()
            compose.onNodeWithTag(button).performClick()
            assertEquals(listOf(event), ran)
        }
    }

    @Test
    fun `not sure if sent has no button unless the screen gives one, and it never runs by itself`() {
        var sends = 0
        var given by mutableStateOf(false)
        compose.setContent {
            SabSortedTheme {
                MessageBubble(
                    "Hi",
                    "9:36",
                    mine = true,
                    state = SendState.UNKNOWN,
                    onRetry = { sends += 1 },
                    onSendAgain = { sends += 1 }.takeIf { given },
                )
            }
        }
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        given = true
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(60_000)
        assertEquals(0, sends)
    }

    @Test
    fun `the buttons under and inside a bubble are big enough and have words`() {
        var reason by mutableStateOf<String?>("No signal")
        compose.setContent {
            SabSortedTheme {
                MessageBubble(
                    "Hi",
                    "9:38",
                    mine = true,
                    state = SendState.FAILED,
                    failedReason = reason,
                    onRetry = {},
                    onWhy = {},
                    whyLabel = "Why is this in Money?",
                )
            }
        }
        listOf("component_message_retry", "component_message_why").forEach {
            compose.onNodeWithTag(it).assertHeightIsAtLeast(Size.touch).assertWidthIsAtLeast(Size.touch)
        }
        compose.onNodeWithText(words(R.string.component_retry_reason, "No signal")).assertExists()
        reason = null
        compose.waitForIdle()
        compose.onNodeWithText(words(R.string.component_retry)).assertExists()
    }

    @Test
    fun `what a slot writes takes the bubble's own text colour`() {
        var mine by mutableStateOf(false)
        var seen = Color.Unspecified
        var wanted = Color.Unspecified
        compose.setContent {
            SabSortedTheme(ThemeMode.DARK) {
                val colours = MaterialTheme.colorScheme
                wanted = if (mine) colours.onPrimaryContainer else colours.onSurface
                MessageBubble("Hi", "9:40", mine = mine, below = { seen = LocalContentColor.current })
            }
        }
        compose.waitForIdle()
        assertEquals(wanted, seen)
        mine = true
        compose.waitForIdle()
        assertEquals(wanted, seen)
    }

    @Test
    fun `with one link off, none can be tapped`() {
        val text = "a.example\nb.example"
        var taps = 0
        compose.setContent {
            SabSortedTheme {
                val links = listOf(MessageLink(0, 9, off = true), MessageLink(10, 19))
                MessageBubble(text, "7:15", mine = false, links = links, onLink = { taps++ })
            }
        }
        val node = compose.onNodeWithText(text, useUnmergedTree = true)
        val string = node.fetchSemanticsNode().config[SemanticsProperties.Text].single()
        assertTrue(string.getLinkAnnotations(0, text.length).isEmpty())
        assertEquals(2, string.spanStyles.count { it.item.textDecoration == TextDecoration.LineThrough })
        node.performTouchInput { click(bottomCenter.copy(x = 10f, y = height * 0.75f)) }
        assertEquals(0, taps)
    }

    @Test
    fun `a picture is said to be a picture message, or what the screen calls it`() {
        var described by mutableStateOf<String?>(null)
        compose.setContent {
            SabSortedTheme {
                MessageBubble("", "8:41", mine = false, sender = "Asha", picture = {}, pictureDescription = described)
            }
        }
        assertEquals(listOf("Asha", words(R.string.component_picture_message), "8:41"), said())
        described = "A table with two cups"
        compose.waitForIdle()
        assertEquals(listOf("Asha", "A table with two cups", "8:41"), said())
    }

    @Test
    fun `no test tag holds the message, a code or the sender`() {
        compose.setContent {
            SabSortedTheme {
                MessageBubble(
                    "482915 is your Kartly code a.example",
                    "9:40",
                    mine = false,
                    sender = "Kartly",
                    links = listOf(MessageLink(27, 36)),
                    onWhy = {},
                    picture = {},
                    below = { CodeButton("482915", false, {}) },
                )
            }
        }
        assertEquals(emptyList<String>(), compose.tagsHolding("482915", "4 8 2", "Kartly", "a.example"))
    }
}
