package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

/** In landscape the camera's cutout is at a side. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w800dp-h360dp-land-xhdpi")
class BarInsetsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val items = List(2) { BarItem(R.drawable.ic_inbox, "All", "bar_item_$it") }

    @Test
    fun `the items stay clear of a side cutout and the colour fills the width`() {
        compose.setContent { SabSortedTheme { BottomBar(items, 0, {}) } }
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(CUTOUT, 0, CUTOUT, 0))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
        }
        compose.waitForIdle()
        val bar = compose.onNodeWithTag("component_bottom_bar").whole()
        val first = compose.onNodeWithTag("bar_item_0").whole()
        val last = compose.onNodeWithTag("bar_item_1").whole()
        assertEquals(0f, bar.left, 0f)
        assertEquals(1600f, bar.width, 0f)
        assertTrue("first item starts at ${first.left}", first.left >= CUTOUT)
        assertTrue("last item ends at ${last.right}", last.right <= bar.width - CUTOUT)
    }
}
