package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A code is read in order to be typed, so no width, text size or length may cut it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class CodeFitScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var width by mutableStateOf(320.dp)
    private var textScale by mutableFloatStateOf(1f)
    private var code by mutableStateOf("4829")
    private var copied by mutableStateOf(false)

    private val codes = listOf("4829", "482915", "48291537", "4829153706", "AB12", "AB12CD", "AB12CD34", "AB12CD34EF")
    private val widths = listOf(320.dp, 360.dp)
    private val scales = listOf(1f, 1.3f, 2f)

    // In a row, which leaves the button the least room it ever has.
    private fun show() =
        compose.setContent {
            Room(width, textScale) {
                GroupCard {
                    MessageRow(
                        avatar = AvatarLook.PlainNumber,
                        name = "Kartly",
                        snippet = "Login code",
                        time = "9:40",
                        onClick = {},
                        onLongClick = {},
                        below = { CodeButton(code, copied, {}) },
                    )
                }
            }
        }

    private fun button() = compose.onNodeWithTag("component_code_button")

    private fun everyCase(check: (String) -> Unit) {
        widths.forEach { room ->
            scales.forEach { scale ->
                codes.forEach {
                    width = room
                    textScale = scale
                    code = it
                    compose.waitForIdle()
                    check("$it at ${room.value.toInt()} dp, text $scale")
                }
            }
        }
    }

    @Test
    fun `every character and the icon are inside the button`() {
        show()
        val faults = mutableListOf<String>()
        everyCase { case ->
            val inside = button().whole()
            val digits = compose.onNodeWithText(groupCode(code), useUnmergedTree = true)
            faults += digits.cuts(inside).map { "$case: $it" }
            val drawn = digits.textLayout().layoutInput
            // In pixels, against 14 sp at the normal text size.
            val size = with(drawn.density) { drawn.style.fontSize.toPx() }
            if (size < 14 * DENSITY - 1) faults += "$case: drawn at $size px"
            val icon = compose.onNodeWithTag("component_code_icon", useUnmergedTree = true).whole()
            if (icon.width < 1f || !inside.containsAll(icon)) faults += "$case: icon $icon not inside $inside"
            if (inside.right > width.value * DENSITY) faults += "$case: button ends at ${inside.right}"
        }
        assertEquals("", faults.joinToString("\n"))
    }

    @Test
    fun `at the normal size the word OTP is there`() {
        show()
        code = "482915"
        compose.onNodeWithText("OTP", useUnmergedTree = true).fetchSemanticsNode()
    }

    @Test
    fun `the button keeps its size when it says Copied`() {
        show()
        val faults = mutableListOf<String>()
        everyCase { case ->
            val before = button().fetchSemanticsNode().size
            copied = true
            compose.waitForIdle()
            val inside = button().whole()
            val after = button().fetchSemanticsNode().size
            if (before != after) faults += "$case: $before became $after"
            val word = compose.onNodeWithText("Copied", useUnmergedTree = true)
            faults += word.cuts(inside).map { "$case: Copied: $it" }
            copied = false
            compose.waitForIdle()
        }
        assertEquals("", faults.joinToString("\n"))
    }
}
