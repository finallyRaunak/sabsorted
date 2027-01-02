package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import com.itoolverse.sabsorted.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The list of sections and the way to jump to one. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w360dp-h800dp-notnight-xhdpi")
class GallerySectionsSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `colours come first, the app icon after the parts, and no key twice`() {
        val keys = gallerySections.map { it.key }
        assertEquals("colours", keys.first())
        assertEquals(keys.indexOf("small") + 1, keys.indexOf("app-icon"))
        assertEquals(keys.distinct(), keys)
    }

    @Test
    fun `every section is in the list under one heading`() {
        compose.setContent { GalleryScreen() }
        gallerySections.forEach {
            compose.onNodeWithTag("lab_gallery_list").performScrollToKey(it.key)
            compose.onAllNodes(isHeading() and hasText(words(it.title))).assertCountEquals(1)
        }
    }

    @Test
    fun `a name at the top jumps to its section`() {
        compose.setContent { GalleryScreen() }
        val first = gallerySections.first()
        compose.onNodeWithTag("lab_gallery_jump_${first.key}").assertTouchSize().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("lab_gallery_heading_${first.key}").assertIsDisplayed()
        compose.onNodeWithTag("lab_gallery_jump_top").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(words(R.string.lab_gallery_title)).assertCountEquals(1)
    }
}
