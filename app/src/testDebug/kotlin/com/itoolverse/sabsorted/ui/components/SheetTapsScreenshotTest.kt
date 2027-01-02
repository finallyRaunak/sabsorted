package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The times between the first finger going up and the second going down.
private val GAPS = listOf(0L, 16L, 32L, 48L, 64L, 96L)

// Draws no picture: a real sheet that is tapped twice while it closes.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class SheetTapsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var open by mutableStateOf(false)
    private var picks = 0
    private var dismissed = 0

    private fun show(content: @androidx.compose.runtime.Composable ColumnScope.(close: () -> Unit) -> Unit) =
        compose.setContent {
            SabSortedTheme {
                if (open) {
                    ActionSheet(
                        onDismiss = {
                            open = false
                            dismissed++
                        },
                    ) { close -> content(close) }
                }
            }
        }

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    // What each gap gave, as "gap: picks dismissed open".
    private fun twice(
        tag: String,
        tap: () -> Unit,
    ): List<String> =
        GAPS.map { gap ->
            picks = 0
            dismissed = 0
            compose.mainClock.autoAdvance = true
            open = true
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            tap()
            if (gap > 0) compose.mainClock.advanceTimeBy(gap)
            if (exists(tag)) tap()
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            val result = "$gap: $picks $dismissed ${exists(tag)}"
            open = false
            compose.waitForIdle()
            result
        }

    private fun touch(tag: String): () -> Unit =
        {
            compose.onNodeWithTag(tag).performTouchInput {
                down(center)
                up()
            }
            Unit
        }

    // As a screen reader clicks.
    private fun act(tag: String): () -> Unit =
        {
            compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
            Unit
        }

    private fun once(picked: Int) = GAPS.map { "$it: $picked 1 false" }

    private fun tiles() =
        show { close ->
            SheetTiles(listOf(SheetTile(R.drawable.ic_tag, "Offers", "test_tile")), null, {
                picks++
                close()
            })
        }

    private fun sims() =
        show { close ->
            SimChoice(listOf(SimOption(2, "Gagan", "test_sim")), null) {
                picks++
                close()
            }
        }

    @Test
    fun `a tile tapped twice is picked once and the sheet closes`() {
        tiles()
        assertEquals(once(1), twice("test_tile", touch("test_tile")))
    }

    @Test
    fun `a SIM tapped twice is chosen once and the sheet closes`() {
        sims()
        assertEquals(once(1), twice("test_sim", touch("test_sim")))
    }

    @Test
    fun `two clicks from a screen reader pick once`() {
        tiles()
        assertEquals(once(1), twice("test_tile", act("test_tile")))
    }

    @Test
    fun `close tapped twice closes once`() {
        show { close -> TextOnlyButton("Close", close, testTag = "test_close") }
        assertEquals(once(0), twice("test_close", touch("test_close")))
    }

    // The next showing of the same sheet takes a pick again.
    @Test
    fun `each showing takes one pick`() {
        tiles()
        repeat(2) {
            picks = 0
            open = true
            compose.waitForIdle()
            touch("test_tile")()
            compose.waitForIdle()
            assertEquals(1, picks)
        }
    }
}
