package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ClosedMessageBox
import com.itoolverse.sabsorted.ui.components.MessageBox
import com.itoolverse.sabsorted.ui.components.SmsCount
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val SEND = "component_message_box_send"
private const val SIM = "component_message_box_sim"
private const val FIELD = "component_message_box_field"

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ComposerSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val text = TextFieldState()
    private var sim by mutableStateOf<Int?>(1)
    private var picture by mutableStateOf(false)
    private var sends = 0

    private fun words(
        id: Int,
        vararg with: Any,
    ) = context.getString(id, *with)

    private fun show() =
        compose.setContent {
            SabSortedTheme {
                MessageBox(
                    state = text,
                    sim = sim,
                    onSim = {},
                    onSend = { sends++ },
                    onAddPicture = {},
                    count = SmsCount(147, 1),
                    picture = if (picture) ({ Text("thumb") }) else null,
                    pictureSize = "240 KB",
                )
            }
        }

    private fun write(value: String) {
        text.setTextAndPlaceCursorAtEnd(value)
        compose.waitForIdle()
    }

    private fun send() = compose.onNodeWithTag(SEND)

    @Test
    fun `Send is off with nothing to send, and says so`() {
        show()
        send().assertIsNotEnabled().assertContentDescriptionEquals(words(R.string.component_send))
        write("  \n ")
        send().assertIsNotEnabled()
        write("See you")
        send().assertIsEnabled().performClick()
        assertEquals(1, sends)
        write("")
        send().assertIsNotEnabled()
        picture = true
        compose.waitForIdle()
        send().assertIsEnabled()
    }

    @Test
    fun `the chosen SIM is shown in words, and a missing one asks again and keeps the text`() {
        show()
        write("Reaching by 6")
        compose.onNodeWithTag(SIM).assertTextContains(words(R.string.component_sim, 1))
        val label =
            compose
                .onNodeWithTag(SIM)
                .fetchSemanticsNode()
                .config[SemanticsActions.OnClick]
                .label
        assertEquals(words(R.string.component_change_sim), label)
        sim = 2
        compose.waitForIdle()
        compose.onNodeWithTag(SIM).assertTextContains(words(R.string.component_sim, 2))
        sim = null
        compose.waitForIdle()
        compose.onNodeWithTag(SIM).assertContentDescriptionEquals(words(R.string.component_choose_sim))
        send().assertIsNotEnabled()
        assertEquals("Reaching by 6", text.text.toString())
        compose.onNodeWithTag(FIELD).assertTextContains("Reaching by 6")
    }

    @Test
    fun `the count is the caller's, and the controls are big enough and named`() {
        picture = true
        show()
        compose
            .onNodeWithText(
                context.resources.getQuantityString(R.plurals.component_sms_count, 147, 147, 1),
            ).assertExists()
        compose.onNodeWithText("240 KB").assertExists()
        compose.onNodeWithContentDescription(words(R.string.component_add_picture)).assertExists()
        compose.onNodeWithContentDescription(words(R.string.component_remove_picture)).assertExists()
        listOf(SEND, SIM, FIELD, "component_message_box_add", "component_message_box_remove").forEach {
            compose.onNodeWithTag(it).assertHeightIsAtLeast(Size.touch).assertWidthIsAtLeast(Size.touch)
        }
        // The field keeps its name once something is written.
        write("x")
        compose.onNodeWithTag(FIELD).assertTextContains(words(R.string.component_message_hint))
    }

    @Test
    fun `many lines grow the box to its limit, and no further`() {
        show()

        fun height() = compose.onNodeWithTag(FIELD).getBoundsInRoot().height
        val one = height()
        write("a\nb\nc")
        val three = height()
        assertTrue("$one then $three", three > one)
        write("line\n".repeat(40))
        assertEquals(Size.touch.value * 3, height().value, 1f)
    }

    @Test
    fun `a sender that cannot be answered has no field`() {
        compose.setContent { SabSortedTheme { ClosedMessageBox() } }
        compose.onNodeWithText(words(R.string.component_cannot_reply)).assertExists()
        compose.onNodeWithTag(FIELD).assertDoesNotExist()
        compose.onNodeWithTag(SEND).assertDoesNotExist()
    }

    // Both before anything is drawn again, which two gestures of the test's finger would not be.
    private fun tapTwiceAtOnce() {
        val click = send().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread {
            click()
            click()
        }
    }

    @Test
    fun `two taps in one frame send once, and a refused send can be tried again`() {
        picture = true
        show()
        compose.mainClock.autoAdvance = false
        tapTwiceAtOnce()
        assertEquals(1, sends)
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        send().performClick()
        assertEquals(2, sends)
    }

    @Test
    fun `a caller that takes the draft gets one send from two taps`() {
        compose.setContent {
            SabSortedTheme {
                MessageBox(text, 1, {}, {
                    sends++
                    text.clearText()
                }, {})
            }
        }
        write("Hello")
        compose.mainClock.autoAdvance = false
        tapTwiceAtOnce()
        assertEquals(1, sends)
    }

    @Test
    fun `no test tag holds the draft`() {
        show()
        write("482915 for Kartly")
        assertEquals(emptyList<String>(), compose.tagsHolding("482915", "Kartly"))
    }
}
