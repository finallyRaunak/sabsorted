@file:OptIn(ExperimentalComposeUiApi::class)

package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import android.content.ClipboardManager
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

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

    private var hidden = 0

    private val keyboard =
        object : SoftwareKeyboardController {
            override fun show() = Unit

            override fun hide() {
                hidden++
            }
        }

    private fun withKeyboard(content: @Composable () -> Unit) =
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                SabSortedTheme { Column { content() } }
            }
        }

    @Test
    fun `done runs the callback and closes the keyboard`() {
        var done = 0
        withKeyboard { PassphraseField(TextFieldState(), false, {}, onDone = { done++ }, testTag = "pass") }
        compose.onNodeWithTag("pass").performImeAction()
        assertEquals(1, done)
        assertEquals(1, hidden)
    }

    @Test
    fun `done closes the keyboard with no callback given`() {
        withKeyboard {
            PassphraseField(TextFieldState(), false, {}, testTag = "pass")
            RecipientField(TextFieldState(), false, {}, testTag = "to")
        }
        compose.onNodeWithTag("pass").performImeAction()
        compose.onNodeWithTag("to").performImeAction()
        assertEquals(2, hidden)
    }

    @Test
    fun `next goes from the first passphrase to the second`() {
        var asked = 0
        withKeyboard {
            PassphraseField(
                TextFieldState(),
                false,
                {},
                testTag = "first",
                imeAction = ImeAction.Next,
                onDone = { asked++ },
            )
            PassphraseField(TextFieldState(), false, {}, testTag = "second")
        }
        compose.onNodeWithTag("first").performClick().performImeAction()
        compose.onNodeWithTag("second").assertIsFocused()
        assertEquals(1, asked)
    }

    @Test
    fun `the recipient and search actions reach the caller`() {
        var to = 0
        var search = 0
        withKeyboard {
            RecipientField(TextFieldState(), false, {}, onDone = { to++ }, testTag = "to")
            SearchField(TextFieldState(), onSearch = { search++ }, testTag = "search")
        }
        compose.onNodeWithTag("to").performImeAction()
        compose.onNodeWithTag("search").performImeAction()
        assertEquals(1, to)
        assertEquals(1, search)
    }

    @Test
    fun `the recipient's error is spoken with its field`() {
        compose.setContent {
            SabSortedTheme {
                RecipientField(TextFieldState("98 12"), false, {}, error = "Too short", testTag = "to")
            }
        }
        assertEquals("Too short", node("to").config.getOrNull(SemanticsProperties.Error))
        compose.onNodeWithText("Too short").assertDoesNotExist()
    }

    @Test
    fun `line breaks never get into a passphrase, and all else stays`() {
        val state = TextFieldState()
        compose.setContent { SabSortedTheme { PassphraseField(state, false, {}, testTag = "pass") } }
        compose.onNodeWithTag("pass").performTextInput(" man\ngo\r\n ri\u2028ver\u000B\u000C\u0085\u2029 ")
        assertEquals(" mango river ", state.text.toString())
    }

    @Test
    fun `a line break in a recipient or a search becomes a space`() {
        val to = TextFieldState()
        val search = TextFieldState()
        compose.setContent {
            SabSortedTheme {
                Column {
                    RecipientField(to, false, {}, testTag = "to")
                    SearchField(search, testTag = "search")
                }
            }
        }
        compose.onNodeWithTag("to").performTextInput("98\r\n12\n34")
        compose.onNodeWithTag("search").performTextInput("green\u2028leaf")
        assertEquals("98 12 34", to.text.toString())
        assertEquals("green leaf", search.text.toString())
    }

    private fun clipboard() =
        RuntimeEnvironment
            .getApplication()
            .getSystemService(ClipboardManager::class.java)
            .primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()

    // Select all, then the keys that copy and cut.
    private fun selectCopyAndCut(tag: String) {
        compose.onNodeWithTag(tag).performClick().performTextInputSelection(TextRange(0, SECRET.length))
        // A keyboard's own Copy and Cut keys. Ctrl with a letter types the letter under Robolectric.
        listOf(NativeKeyEvent.KEYCODE_COPY, NativeKeyEvent.KEYCODE_CUT).forEach { code ->
            listOf(NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.ACTION_UP).forEach { action ->
                val event = NativeKeyEvent(action, code)
                compose.onNodeWithTag(tag).performKeyPress(ComposeKeyEvent(event))
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a hidden passphrase cannot be copied or cut`() {
        val secret = TextFieldState(SECRET)
        val plain = TextFieldState(SECRET)
        compose.setContent {
            SabSortedTheme {
                Column {
                    PassphraseField(secret, false, {}, testTag = "pass")
                    SearchField(plain, testTag = "search")
                }
            }
        }
        selectCopyAndCut("pass")
        assertEquals(null, clipboard())
        assertEquals(SECRET, secret.text.toString())
        assertFalse(SemanticsActions.CopyText in node("pass").config)
        assertFalse(SemanticsActions.CutText in node("pass").config)
        // The same keys do copy from a field with nothing to hide, so the silence above means something.
        selectCopyAndCut("search")
        assertEquals(SECRET, clipboard())
        assertEquals("the cut key cuts there", "", plain.text.toString())
    }
}
