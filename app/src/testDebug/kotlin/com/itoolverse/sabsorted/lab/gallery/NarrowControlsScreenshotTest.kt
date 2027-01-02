package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CategoryRow
import com.itoolverse.sabsorted.ui.components.CheckRow
import com.itoolverse.sabsorted.ui.components.ChoiceChip
import com.itoolverse.sabsorted.ui.components.ColourSwatches
import com.itoolverse.sabsorted.ui.components.FilledButton
import com.itoolverse.sabsorted.ui.components.PassphraseField
import com.itoolverse.sabsorted.ui.components.PersonChip
import com.itoolverse.sabsorted.ui.components.RecipientField
import com.itoolverse.sabsorted.ui.components.SettingsRow
import com.itoolverse.sabsorted.ui.components.SwitchRow
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.ThemeColour
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The controls on the narrowest screen with text twice its size, sized in a straight line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "hi-w320dp-h640dp-xhdpi")
class NarrowControlsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, 2f)) {
                SabSortedTheme { Column(Modifier.verticalScroll(rememberScrollState())) { content() } }
            }
        }

    // Where the node really is: boundsInRoot is cut to what can be seen, and so hides what is pushed out.
    private fun assertInside(
        what: String,
        node: SemanticsNode,
    ) {
        val bounds = Rect(node.positionInRoot, node.size.toSize())
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$what is pushed out: $bounds", bounds.left >= root.left && bounds.right <= root.right)
    }

    private fun assertWhole(words: String) {
        val node = compose.onNodeWithText(words, useUnmergedTree = true)
        node.performScrollTo()
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val layout = layouts.single()
        assertFalse("$words is cut at the bottom", layout.didOverflowHeight)
        assertFalse("$words ends in an ellipsis", layout.isLineEllipsized(layout.lineCount - 1))
        assertInside(words, node.fetchSemanticsNode())
    }

    private fun assertControl(
        what: String,
        node: SemanticsNodeInteraction,
    ) {
        node.performScrollTo()
        node.assertTouchSize()
        assertInside(what, node.fetchSemanticsNode())
    }

    private fun assertTag(tag: String) = assertControl(tag, compose.onNodeWithTag(tag))

    @Test
    fun `button and chip labels are whole`() {
        val again = words(R.string.lab_gallery_control_try_again)
        val app = words(R.string.lab_gallery_control_set_sms_app)
        val later = words(R.string.lab_gallery_control_not_now)
        val chip = words(R.string.lab_gallery_control_chip_month)
        show {
            FilledButton(again, {}, icon = R.drawable.ic_refresh_cw, testTag = "filled")
            FilledButton(app, {}, wide = true, testTag = "wide")
            TextOnlyButton(later, {}, testTag = "text")
            ChoiceChip(chip, true, {}, testTag = "chip")
        }
        listOf(again, app, later, chip).forEach(::assertWhole)
        listOf("filled", "wide", "text", "chip").forEach(::assertTag)
    }

    @Test
    fun `rows keep their words and their switch`() {
        val title = words(R.string.lab_gallery_control_copy_in_alerts)
        val note = words(R.string.lab_gallery_control_lock_first)
        val move = words(R.string.lab_gallery_control_move_future)
        val pass = words(R.string.lab_gallery_control_change_pass)
        val people = words(R.string.lab_gallery_tab_people)
        show {
            SwitchRow(title, true, {}, icon = R.drawable.ic_copy, note = note, testTag = "switch")
            CheckRow(move, false, {}, testTag = "check")
            SettingsRow(pass, icon = R.drawable.ic_lock, onClick = {}, testTag = "row")
            CategoryRow(people, R.drawable.ic_users, true, {}, testTag = "category")
        }
        listOf(title, note, move, pass, people).forEach(::assertWhole)
        listOf("switch", "check", "row", "category").forEach(::assertTag)
    }

    @Test
    fun `fields keep their buttons`() {
        val hint = words(R.string.component_recipient_hint)
        val number = words(R.string.lab_gallery_control_person_number)
        val error = words(R.string.lab_gallery_control_pass_mismatch)
        show {
            RecipientField(TextFieldState(), false, {}, testTag = "to")
            PersonChip("Maa", number, {})
            PassphraseField(TextFieldState("mango"), false, {}, error = error, testTag = "pass")
        }
        assertWhole(hint)
        assertWhole(number)
        assertTag("to")
        assertTag("component_recipient_field_keys")
        assertTag("component_person_chip_remove")
        val eye = compose.onNodeWithContentDescription(words(R.string.component_show_passphrase))
        assertControl("eye", eye)
        assertTag("pass")
    }

    @Test
    fun `the key button grows around its word`() {
        show { RecipientField(TextFieldState(), false, {}) }
        val button = compose.onNodeWithTag("component_recipient_field_keys").fetchSemanticsNode()
        val word = compose.onNodeWithText("123", useUnmergedTree = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        word.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        // Not didOverflowWidth: with no wrapping it compares with a paragraph as wide as the room offered.
        val needed = layouts.single().multiParagraph.maxIntrinsicWidth
        assertTrue("the word is cut: $needed px in ${word.size.width}", needed <= word.size.width)
        assertTrue("the word sticks out of its button", word.size.width <= button.size.width)
        assertInside("123", word)
    }

    @Test
    fun `every colour keeps its name`() {
        show { ColourSwatches(ThemeColour.BLUE, {}) }
        listOf(
            R.string.component_colour_blue,
            R.string.component_colour_mint,
            R.string.component_colour_iris,
            R.string.component_colour_rose,
            R.string.component_colour_amber,
        ).forEach { assertWhole(words(it)) }
        ThemeColour.entries.forEach { assertTag("component_swatch_${it.name.lowercase()}") }
    }
}
