package com.itoolverse.sabsorted.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.itoolverse.sabsorted.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bubbles and the message box with the largest text on a narrow screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "hi-w360dp-h800dp-xhdpi")
class ChatLargeTextScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun words(
        id: Int,
        vararg with: Any,
    ) = context.getString(id, *with)

    private fun node(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    @Test
    fun `the message box keeps every control whole and room to write`() {
        compose.setContent {
            Room(320.dp, 2f) {
                MessageBox(
                    state = TextFieldState("शाम तक घर पहुँच जाऊँगी"),
                    sim = null,
                    onSim = {},
                    onSend = {},
                    onAddPicture = {},
                    count = SmsCount(1480, 10),
                    picture = { Text("x") },
                    pictureSize = "240 KB",
                )
            }
        }
        val box = compose.onNodeWithTag("component_message_box").whole()
        listOf("add", "send", "sim", "remove", "field").forEach {
            val control = compose.onNodeWithTag("component_message_box_$it").whole()
            assertTrue("$it $control", control.width >= 48 * DENSITY && control.height >= 48 * DENSITY)
            assertTrue("$it $control outside $box", box.containsAll(control))
        }
        val field = compose.onNodeWithTag("component_message_box_field").whole()
        // Half of the field's box, which is the screen less the two buttons and the gaps.
        assertTrue("field ${field.width}", field.width >= (320 - 16 - 48 - 48 - 8) * DENSITY / 2)
        listOf(
            words(R.string.component_choose),
            context.resources.getQuantityString(R.plurals.component_sms_count, 1480, 1480, 10),
            words(R.string.component_picture_message),
            "240 KB",
        ).forEach { assertEquals(it, emptyList<String>(), node(it).cuts(box).filterNot(::isWordBreak)) }
    }

    @Test
    fun `time, SIM, state and the retry words of a bubble are whole`() {
        compose.setContent {
            Room(320.dp, 2f) {
                MessageBubble(
                    "हाँ",
                    "सुबह 11:20",
                    mine = true,
                    sim = 2,
                    state = SendState.UNKNOWN,
                    onSendAgain = {},
                    onWhy = {},
                    whyLabel = "?",
                    tags = { Tag(TagKind.DEBIT, "₹1,24,500.75 कटे") },
                )
            }
        }
        val screen = compose.onNodeWithTag("component_message_bubble").whole()
        listOf(
            words(R.string.component_time_sim, "सुबह 11:20", 2),
            words(R.string.component_not_sure),
            "₹1,24,500.75 कटे",
        ).forEach { assertEquals(it, emptyList<String>(), node(it).cuts(screen).filterNot(::isWordBreak)) }
        val why = compose.onNodeWithTag("component_message_why").whole()
        assertTrue("$why outside $screen", screen.containsAll(why) && why.width >= 48 * DENSITY)
        val again = compose.onNodeWithText(words(R.string.component_send_again), useUnmergedTree = true)
        assertEquals(emptyList<String>(), again.cuts(again.whole()))
    }

    // Wrapped between words is fine here: these are sentences, not codes.
    private fun isWordBreak(fault: String) = fault == "a line breaks inside a group"
}
