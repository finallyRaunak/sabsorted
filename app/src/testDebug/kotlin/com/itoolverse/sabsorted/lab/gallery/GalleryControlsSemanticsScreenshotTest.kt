package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.ThemeColour
import com.itoolverse.sabsorted.ui.theme.colourScheme
import com.itoolverse.sabsorted.ui.theme.tones
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The choices at the top of the gallery, read back from inside a section. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "en-w360dp-h1600dp-notnight-xhdpi")
class GalleryControlsSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var primary = Color.Unspecified
    private var page = Color.Unspecified
    private var fontScale = 0f
    private var word = ""
    private var counted = ""

    private val probe =
        GallerySection("probe", R.string.lab_gallery_tags) {
            primary = MaterialTheme.colorScheme.primary
            page = MaterialTheme.tones.page
            fontScale = LocalDensity.current.fontScale
            word = stringResource(R.string.lab_gallery_tags)
            counted = pluralStringResource(R.plurals.component_selected, 2, 2)
            Text("probe")
        }

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun choose(tag: String): SemanticsNodeInteraction {
        node(tag).performClick()
        compose.waitForIdle()
        return node(tag).assertIsSelected()
    }

    private fun show() = compose.setContent { GalleryScreen(sections = listOf(probe)) }

    @Test
    fun `the mode changes the theme, and black has a black page`() {
        show()
        node("lab_gallery_system_chip").assertIsSelected()
        choose("lab_gallery_dark_chip")
        assertEquals(colourScheme(ThemeColour.BLUE, dark = true, black = false).surfaceContainerLowest, page)
        choose("lab_gallery_black_chip")
        assertEquals(Color.Black, page)
        node("lab_gallery_dark_chip").assertIsNotSelected()
        choose("lab_gallery_light_chip")
        assertEquals(colourScheme(ThemeColour.BLUE, dark = false, black = false).surfaceContainer, page)
    }

    @Test
    fun `the colour changes the theme`() {
        show()
        choose("component_swatch_rose")
        assertEquals(colourScheme(ThemeColour.ROSE, dark = false, black = false).primary, primary)
    }

    @Test
    fun `the text size grows the sections and not the controls`() {
        show()
        node("lab_gallery_size_100_chip").assertIsSelected()
        val height = node("lab_gallery_light_chip").fetchSemanticsNode().size
        choose("lab_gallery_size_130_chip")
        assertEquals(1.3f, fontScale)
        choose("lab_gallery_size_200_chip")
        assertEquals(2f, fontScale)
        assertEquals(height, node("lab_gallery_light_chip").fetchSemanticsNode().size)
    }

    @Test
    fun `the language changes words and plurals in the sections only`() {
        show()
        node("lab_gallery_language_phone_chip").assertIsSelected()
        choose("lab_gallery_language_hi_chip")
        assertEquals("टैग", word)
        assertEquals("2 चुने गए", counted)
        compose.onAllNodesWithText("Same as phone").assertCountEquals(2)
        compose.onNodeWithText("टैग").assertExists()
        choose("lab_gallery_language_en_chip")
        assertEquals("Tags", word)
        assertEquals("2 selected", counted)
    }

    @Test
    fun `the choices survive the screen being made again`() {
        val tester = StateRestorationTester(compose)
        tester.setContent { GalleryScreen(sections = listOf(probe)) }
        val chosen =
            listOf(
                "lab_gallery_black_chip",
                "component_swatch_mint",
                "lab_gallery_size_200_chip",
                "lab_gallery_language_hi_chip",
            )
        chosen.forEach { choose(it) }
        primary = Color.Unspecified
        tester.emulateSavedInstanceStateRestore()
        chosen.forEach { node(it).assertIsSelected() }
        assertEquals(colourScheme(ThemeColour.MINT, dark = true, black = true).primary, primary)
        assertEquals(Color.Black, page)
        assertEquals(2f, fontScale)
        assertEquals("टैग", word)
    }

    @Test
    fun `each choice is a radio button of full size`() {
        show()
        listOf("light", "dark", "black", "system", "size_100", "size_130", "size_200")
            .plus(listOf("language_phone", "language_en", "language_hi"))
            .forEach {
                node("lab_gallery_${it}_chip").assertRole(Role.RadioButton).assertTouchSize()
            }
    }
}
