package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.FloatingAction
import com.itoolverse.sabsorted.ui.components.FloatingButtons
import com.itoolverse.sabsorted.ui.theme.LocalMotion
import com.itoolverse.sabsorted.ui.theme.Motion
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SEARCH = "component_fab_search"
private const val WRITE = "test_fab_write"
private const val TOP = "component_fab_top"

/** The floating buttons over a real list: which can be reached, and what go to top does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class FloatingSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun text(
        id: Int,
        vararg values: Any,
    ) = RuntimeEnvironment.getApplication().getString(id, *values)

    private val list = LazyListState()
    private lateinit var scope: CoroutineScope
    private val taps = mutableListOf<String>()

    private fun show(
        rows: Int,
        motion: Motion? = null,
    ) = compose.setContent {
        SabSortedTheme {
            CompositionLocalProvider(LocalMotion provides (motion ?: LocalMotion.current)) {
                scope = rememberCoroutineScope()
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(state = list) {
                        items(rows) { Text("Row $it", Modifier.height(80.dp)) }
                    }
                    FloatingButtons(
                        list = list,
                        onSearch = { taps += "search" },
                        main = FloatingAction(R.drawable.ic_pencil, "New message", WRITE) { taps += "write" },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
    }

    private fun scrollDown(pixels: Float) {
        compose.runOnIdle { scope.launch { list.animateScrollBy(pixels) } }
        compose.mainClock.advanceTimeBy(600)
    }

    private fun assertButton(
        tag: String,
        label: String,
    ) = compose
        .onNodeWithTag(tag)
        .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        .assertContentDescriptionEquals(label)
        .assertWidthIsAtLeast(Size.fab)
        .assertHeightIsAtLeast(Size.fab)

    private fun assertGone(vararg tags: String) = tags.forEach { compose.onNodeWithTag(it).assertDoesNotExist() }

    @Test
    fun `at rest there are search and write`() {
        show(rows = 100)
        assertButton(SEARCH, text(R.string.component_search)).performClick()
        assertButton(WRITE, "New message").performClick()
        assertGone(TOP)
        assertEquals(listOf("search", "write"), taps)
    }

    @Test
    fun `after a scroll only go to top can be reached, and search and write come back`() {
        show(rows = 100)
        compose.mainClock.autoAdvance = false
        scrollDown(2000f)
        assertButton(TOP, text(R.string.component_go_to_top))
        assertGone(SEARCH, WRITE)
        compose.mainClock.advanceTimeBy(2400)
        assertButton(SEARCH, text(R.string.component_search))
        assertButton(WRITE, "New message")
        assertGone(TOP)
    }

    @Test
    fun `a button that is leaving cannot be reached`() {
        show(rows = 100)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { scope.launch { list.animateScrollBy(2000f) } }
        // The first frames of the movement, well inside the buttons' own.
        compose.mainClock.advanceTimeBy(64)
        assertGone(SEARCH, WRITE)
    }

    @Test
    fun `go to top takes a long list to its start and then leaves`() {
        show(rows = 500)
        compose.mainClock.autoAdvance = false
        scrollDown(30_000f)
        compose.onNodeWithTag(TOP).performClick()
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle { assertTrue("still on the way", list.firstVisibleItemIndex > 0) }
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle {
            assertEquals(0, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
        }
        assertGone(TOP)
        assertButton(SEARCH, text(R.string.component_search))
    }

    @Test
    fun `with no movements go to top jumps`() {
        show(rows = 500, motion = Motion(0, 0))
        compose.mainClock.autoAdvance = false
        scrollDown(30_000f)
        compose.onNodeWithTag(TOP).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle { assertEquals(0, list.firstVisibleItemIndex) }
    }

    private fun tapBoth() {
        compose.onNodeWithTag(SEARCH).performClick()
        compose.onNodeWithTag(WRITE).performClick()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun untilSearchShows() =
        compose.mainClock.advanceTimeUntil(timeoutMillis = 5000) {
            compose.onAllNodesWithTag(SEARCH).fetchSemanticsNodes().isNotEmpty()
        }

    private fun assertDeafForAMoment() {
        tapBoth()
        compose.mainClock.advanceTimeBy(300)
        tapBoth()
        compose.runOnIdle { assertEquals(emptyList<String>(), taps) }
        compose.mainClock.advanceTimeBy(200)
        tapBoth()
        compose.runOnIdle { assertEquals(listOf("search", "write"), taps) }
    }

    @Test
    fun `when the wait ends, taps do nothing for a moment`() {
        show(rows = 100)
        compose.mainClock.autoAdvance = false
        scrollDown(2000f)
        untilSearchShows()
        assertDeafForAMoment()
    }

    @Test
    fun `after go to top, taps do nothing for a moment`() {
        show(rows = 100)
        compose.mainClock.autoAdvance = false
        scrollDown(2000f)
        compose.onNodeWithTag(TOP).performClick()
        untilSearchShows()
        assertDeafForAMoment()
    }

    @Test
    fun `with no movements the buttons change places at once`() {
        show(rows = 100, motion = Motion(0, 0))
        compose.mainClock.autoAdvance = false
        scrollDown(2000f)
        compose.onNodeWithTag(TOP).performClick()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val soon = compose.onNodeWithTag(SEARCH).fetchSemanticsNode().positionInRoot
        compose.mainClock.advanceTimeBy(1000)
        assertEquals(compose.onNodeWithTag(SEARCH).fetchSemanticsNode().positionInRoot, soon)
    }

    @Test
    fun `a short list keeps search and write`() {
        show(rows = 3)
        compose.mainClock.autoAdvance = false
        scrollDown(2000f)
        assertButton(SEARCH, text(R.string.component_search))
        assertButton(WRITE, "New message")
        assertGone(TOP)
    }

    @Test
    fun `a tab with search alone draws no main button`() {
        compose.setContent { SabSortedTheme { FloatingButtons(list, {}, main = null) } }
        assertButton(SEARCH, text(R.string.component_search))
        assertGone(WRITE, TOP)
    }
}
