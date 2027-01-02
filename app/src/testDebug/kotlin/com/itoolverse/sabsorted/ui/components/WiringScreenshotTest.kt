package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Draws no picture: what a component passes on, which its picture cannot show.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class WiringScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun layoutOf(words: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose
            .onNodeWithText(words, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action!!(layouts)
        return layouts.single()
    }

    @Test
    fun `a category row is dragged by the handle it is given`() {
        var drags = 0
        compose.setContent {
            SabSortedTheme {
                val handle = Modifier.pointerInput(Unit) { detectDragGestures { _, _ -> drags++ } }
                CategoryRow("Money", R.drawable.ic_tag, true, {}, handle = handle)
            }
        }
        compose.onNodeWithTag("component_category_handle", useUnmergedTree = true).performTouchInput {
            down(center)
            moveBy(Offset(0f, 200f))
            moveBy(Offset(0f, 100f))
            up()
        }
        assertTrue("drags $drags", drags > 0)
    }

    @Test
    fun `buttons on a coloured banner draw with its colours, and on a plain one with the theme's`() {
        var kind by mutableStateOf(BannerKind.INFO)
        var seen = Color.Unspecified to Color.Unspecified
        var wanted = emptyMap<BannerKind, Pair<Color, Color>>()
        compose.setContent {
            SabSortedTheme {
                val scheme = MaterialTheme.colorScheme
                val tones = com.itoolverse.sabsorted.ui.theme.LocalTones.current
                wanted =
                    mapOf(
                        BannerKind.INFO to (scheme.onSecondaryContainer to scheme.secondaryContainer),
                        BannerKind.PLAIN to (scheme.primary to scheme.onPrimary),
                        BannerKind.WARNING to (tones.due.ink to tones.due.fill),
                        BannerKind.DANGER to (tones.out.ink to tones.out.fill),
                    )
                Banner(kind, R.drawable.ic_info, "Title", "Words") {
                    val inside = MaterialTheme.colorScheme
                    SideEffect { seen = inside.primary to inside.onPrimary }
                }
            }
        }
        BannerKind.entries.forEach {
            kind = it
            compose.waitForIdle()
            assertEquals(it.name, wanted[it], seen)
        }
    }

    @Test
    fun `a tag shows the words of a text that starts with a line break`() {
        compose.setContent { SabSortedTheme { Tag(TagKind.OFFER, "\nHalf price") } }
        compose.onNodeWithText("Half price").assertExists()
    }

    @Test
    fun `the open place has heavier words than the others`() {
        compose.setContent {
            SabSortedTheme {
                val tiles =
                    listOf(
                        SheetTile(R.drawable.ic_tag, "Offers", "test_offers"),
                        SheetTile(R.drawable.ic_ban, "Blocked", "test_blocked"),
                    )
                SheetPanel { SheetTiles(tiles, 0, {}) }
            }
        }
        assertEquals(FontWeight.SemiBold, layoutOf("Offers").layoutInput.style.fontWeight)
        assertEquals(FontWeight.Medium, layoutOf("Blocked").layoutInput.style.fontWeight)
    }

    @Test
    fun `a bubble takes the caller's test tag`() {
        compose.setContent { SabSortedTheme { MessageBubble("Hi", "9:40", mine = true, testTag = "test_bubble") } }
        compose.onNodeWithTag("test_bubble").assertExists()
        compose.onNodeWithTag("component_message_bubble").assertDoesNotExist()
    }

    @Test
    fun `a bubble builds its text again only for other text or links, and calls the newest caller`() {
        val text = "See shop.example"
        var round by mutableStateOf(0)
        var end by mutableStateOf(text.length)
        var called = -1

        fun shown() =
            compose
                .onNodeWithText(text, useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .single()

        compose.setContent {
            val now = round
            SabSortedTheme {
                // A new list and a new event at each run, as a screen that builds them while drawing gives.
                MessageBubble(
                    text,
                    "9:40",
                    mine = false,
                    links = listOf(MessageLink(4, end)),
                    onLink = { called = now },
                    sender = "Asha $now",
                )
            }
        }
        val first = shown()
        round = 1
        compose.waitForIdle()
        assertSame(first, shown())
        val link = shown().getLinkAnnotations(0, text.length).single().item
        (link as androidx.compose.ui.text.LinkAnnotation.Clickable).linkInteractionListener!!.onClick(link)
        assertEquals(1, called)
        end = 10
        compose.waitForIdle()
        assertNotSame(first, shown())
    }

    @Test
    fun `an empty state's button and a top bar's icon do their work`() {
        var taps = 0
        compose.setContent {
            SabSortedTheme {
                androidx.compose.foundation.layout.Column {
                    TopBarAction(R.drawable.ic_x, "Stop", "test_action", { taps++ })
                    val go = EmptyAction(R.drawable.ic_x, "Go", "test_go") { taps++ }
                    EmptyState(R.drawable.ic_tag, "None", "Words", action = go)
                }
            }
        }
        compose.onNodeWithTag("test_action").performSemanticsAction(SemanticsActions.OnClick)
        compose.onNodeWithTag("test_go").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(2, taps)
    }
}
