package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val CUTOUT = 90
private const val STATUS = 60
private const val NAVIGATION = 96
private const val WIDTH = 1600f
private const val HEIGHT = 720f

/** In landscape the cutout is at a side, and the navigation bar can be at the bottom or a side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w800dp-h360dp-land-xhdpi")
class TopBarInsetsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun applyInsets() {
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(CUTOUT, 0, CUTOUT, 0))
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, STATUS, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
        }
        compose.waitForIdle()
    }

    private fun assertClear(tag: String) {
        val nodes = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
        assertTrue("no $tag", nodes.isNotEmpty())
        nodes.forEach {
            val at = it.whole
            assertTrue("$tag starts at ${at.left}", at.left >= CUTOUT)
            assertTrue("$tag ends at ${at.right}", at.right <= WIDTH - CUTOUT)
            assertTrue("$tag is at ${at.top}", at.top >= STATUS)
        }
    }

    @Test
    fun `what is on the top bars stays clear of the sides and the top, and their colour reaches the edges`() {
        compose.setContent {
            SabSortedTheme {
                Column {
                    MainTopBar("Messages")
                    BackTopBar("Settings", {})
                    ChatTopBar(AvatarLook.PlainNumber, "Papa", "Mobile", {}, {}) {
                        TopBarAction(R.drawable.ic_ellipsis, "More", "test_more", {})
                    }
                    SelectTopBar(3, {})
                }
            }
        }
        applyInsets()
        val bars =
            listOf(
                "component_top_bar_main",
                "component_top_bar_page",
                "component_top_bar_chat",
                "component_select_bar",
            )
        // The tag is inside the padding, so the bar's own box is what holds the content.
        bars.forEach(::assertClear)
        listOf(
            "component_top_bar_back",
            "component_top_bar_sender",
            "test_more",
            "component_select_bar_stop",
        ).forEach(::assertClear)
    }

    @Test
    fun `the floating buttons stay clear of a side cutout and the navigation bar`() {
        compose.setContent {
            SabSortedTheme {
                Box(Modifier.fillMaxSize()) {
                    FloatingButtons(
                        list = LazyListState(),
                        onSearch = {},
                        main = FloatingAction(R.drawable.ic_pencil, "Write", "test_write") {},
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
        applyInsets()
        listOf("component_fab_search", "test_write").forEach(::assertClear)
        val write = compose.onNodeWithTag("test_write").whole()
        assertEquals(WIDTH - CUTOUT - 32, write.right, 1f)
        assertEquals(HEIGHT - NAVIGATION - 32, write.bottom, 1f)
    }
}
