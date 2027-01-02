@file:OptIn(ExperimentalComposeUiApi::class)

package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.PassphraseField
import com.itoolverse.sabsorted.ui.components.PersonChip
import com.itoolverse.sabsorted.ui.components.RecipientField
import com.itoolverse.sabsorted.ui.components.SearchField
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SECRET = "mango river lamp"

/** The text fields and the chosen person. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class FieldSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun node(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode()

    // Everything a screen reader can read from a node.
    private fun spoken(tag: String): String {
        val config = node(tag).config
        return listOfNotNull(
            config.getOrNull(SemanticsProperties.EditableText)?.text,
            config.getOrNull(SemanticsProperties.Text)?.joinToString(),
            config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
            config.getOrNull(SemanticsProperties.Error),
        ).joinToString("|")
    }

    private fun passphrase(
        error: String? = null,
        startShown: Boolean = false,
    ) {
        var shown by mutableStateOf(startShown)
        compose.setContent {
            SabSortedTheme {
                PassphraseField(
                    TextFieldState(SECRET),
                    shown,
                    { shown = it },
                    help = "At least 8 characters",
                    error = error,
                    testTag = "pass",
                )
            }
        }
    }

    @Test
    fun `a hidden passphrase is never spoken`() {
        passphrase()
        assertFalse(spoken("pass"), spoken("pass").contains("mango"))
        val config = node("pass").config
        assertEquals("•".repeat(SECRET.length), config[SemanticsProperties.EditableText].text)
        assertNotNull(config.getOrNull(SemanticsProperties.Password))
        assertEquals(true, config.getOrNull(SemanticsProperties.IsPasswordObfuscated))
        assertTrue(spoken("pass").contains(words(R.string.component_passphrase)))
        assertTrue(spoken("pass").contains("At least 8 characters"))
    }

    @Test
    fun `the eye button says what it will do`() {
        passphrase()
        val show = words(R.string.component_show_passphrase)
        val hide = words(R.string.component_hide_passphrase)
        compose
            .onNodeWithContentDescription(show)
            .assertRole(Role.Button)
            .assertTouchSize()
            .performClick()
        assertTrue(spoken("pass").contains(SECRET))
        compose.onNodeWithContentDescription(hide).performClick()
        assertFalse(spoken("pass").contains("mango"))
        compose.onNodeWithContentDescription(show).assertExists()
    }

    @Test
    fun `an error is spoken with its field`() {
        passphrase(error = "The two do not match")
        assertEquals("The two do not match", node("pass").config.getOrNull(SemanticsProperties.Error))
        // Once: the words on screen are not a second stop.
        compose.onNodeWithText("The two do not match").assertDoesNotExist()
    }

    private fun keyboardIs(startShown: Boolean) {
        var info: EditorInfo? = null
        compose.setContent {
            InterceptPlatformTextInput(
                // Asks for the connection as the phone would, and starts no keyboard.
                interceptor = { request, _ ->
                    info = EditorInfo().also { request.createInputConnection(it) }
                    awaitCancellation()
                },
            ) {
                SabSortedTheme { PassphraseField(TextFieldState(), startShown, {}, testTag = "pass") }
            }
        }
        compose.onNodeWithTag("pass").performClick()
        compose.waitForIdle()
        val asked = requireNotNull(info)
        assertTrue(asked.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals(
            EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            asked.inputType and EditorInfo.TYPE_MASK_VARIATION,
        )
        assertEquals(0, asked.inputType and EditorInfo.TYPE_TEXT_FLAG_AUTO_CORRECT)
    }

    @Test
    fun `the keyboard learns nothing from a hidden passphrase`() = keyboardIs(startShown = false)

    @Test
    fun `the keyboard learns nothing from a shown passphrase`() = keyboardIs(startShown = true)

    @Test
    fun `the recipient field offers number keys while empty and clear when not`() {
        val state = TextFieldState()
        var numbers by mutableStateOf(false)
        compose.setContent {
            SabSortedTheme { RecipientField(state, numbers, { numbers = it }, testTag = "to") }
        }
        assertTrue(spoken("to").contains(words(R.string.component_to)))
        assertTrue(spoken("to").contains(words(R.string.component_recipient_hint)))
        compose.onNodeWithTag("to").assertTouchSize()
        compose
            .onNodeWithContentDescription(words(R.string.component_number_keys))
            .assertRole(Role.Button)
            .assertTouchSize()
            .performClick()
        assertTrue(numbers)
        compose.onNodeWithContentDescription(words(R.string.component_letter_keys)).assertExists()
        compose.onNodeWithTag("to").performTextInput("98 12")
        compose.onNodeWithContentDescription(words(R.string.component_clear)).assertTouchSize().performClick()
        assertEquals("", state.text.toString())
    }

    @Test
    fun `the search field keeps its name when it has words`() {
        val state = TextFieldState("green leaf")
        compose.setContent {
            SabSortedTheme { SearchField(state, testTag = "search") }
        }
        assertTrue(spoken("search").contains(words(R.string.component_search)))
        compose.onNodeWithContentDescription(words(R.string.component_clear)).performClick()
        assertEquals("", state.text.toString())
        assertTrue(spoken("search").contains(words(R.string.component_search_hint)))
        compose.onNodeWithContentDescription(words(R.string.component_clear)).assertDoesNotExist()
    }

    @Test
    fun `a chosen person is read once and can be removed`() {
        var removed = 0
        compose.setContent {
            SabSortedTheme {
                Column { PersonChip("Maa", "+91 00000 10001", { removed++ }, testTag = "person") }
            }
        }
        assertTrue(spoken("person").contains("Maa"))
        assertTrue(spoken("person").contains("+91 00000 10001"))
        compose
            .onNodeWithContentDescription(words(R.string.component_remove_person))
            .assertTouchSize()
            .performClick()
        assertEquals(1, removed)
    }
}
