package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The name line, tags and section headers with the largest text on a narrow screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class LargeTextScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private var width by mutableStateOf(320.dp)

    private val name = "Bharat Cooperative Savings and Credit Society of North Bengal"
    private val time = "सुबह 11:20"

    private fun row(
        textScale: Float,
        muted: Boolean = true,
    ) = compose.setContent {
        Room(width, textScale) {
            MessageRow(
                avatar = AvatarLook.PlainNumber,
                name = name,
                snippet = "Your statement is ready",
                time = time,
                onClick = {},
                onLongClick = {},
                unread = true,
                pinned = true,
                muted = muted,
            )
        }
    }

    private fun words(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    @Test
    fun `the name keeps half of its column, and the time is whole`() {
        row(textScale = 2f)
        listOf(320.dp, 360.dp).forEach {
            width = it
            compose.waitForIdle()
            val whole = compose.onNodeWithTag("component_message_row").whole()
            // The row's padding, the avatar and the gap beside it.
            val column = whole.width - (16 + 16 + 46 + 12) * DENSITY
            assertTrue("name ${words(name).whole().width} of $column", words(name).whole().width >= column / 2 - 1)
            assertEquals(emptyList<String>(), words(time).cuts(whole))
        }
    }

    @Test
    fun `at the normal size the time stays beside the name`() {
        width = 360.dp
        row(textScale = 1f, muted = false)
        assertEquals(words(name).whole().center.y, words(time).whole().center.y, 1f)
    }

    @Test
    fun `amounts and dates in tags are whole`() {
        val tags =
            listOf(
                "Debited ₹1,24,500.75",
                "₹1,24,500.75 कटे",
                "Credited ₹52,000",
                "₹2,180 due 2 Jan",
                "29 दिस को पहुँचेगा",
            )
        var text by mutableStateOf(tags.first())
        compose.setContent {
            Room(320.dp, 2f) {
                MessageRow(
                    avatar = AvatarLook.PlainNumber,
                    name = "Nila Bank",
                    snippet = "Paid",
                    time = "9:12",
                    onClick = {},
                    onLongClick = {},
                    below = { Tag(TagKind.DEBIT, text) },
                )
            }
        }
        val faults =
            tags.flatMap { tag ->
                text = tag
                compose.waitForIdle()
                val row = compose.onNodeWithTag("component_message_row").whole()
                words(tag).cuts(row).map { "$tag: $it" }
            }
        assertEquals(emptyList<String>(), faults)
    }

    @Test
    fun `a section header keeps half the line, and its action goes under it`() {
        compose.setContent {
            Room(320.dp, 2f) {
                SectionHeader("Business, initials") { TextButton(onClick = {}) { Text("Show all of them") } }
            }
        }
        val header = words("Business, initials")
        assertTrue("header is ${header.whole().width} px", header.whole().width >= (320 - 24 - 8) * DENSITY / 2 - 1)
        assertEquals(emptyList<String>(), header.cuts(header.whole()))
    }

    @Test
    fun `line breaks in a name or a snippet are shown as spaces`() {
        compose.setContent {
            Room(360.dp, 1f) {
                MessageRow(AvatarLook.PlainNumber, "First\nSecond", "\nDear customer,\n\nbill", "9:12", {}, {})
            }
        }
        words("First Second").fetchSemanticsNode()
        words("Dear customer, bill").fetchSemanticsNode()
    }

    @Test
    fun `an empty snippet or a blank name keeps the row's height, and unread is still said`() {
        var shownName by mutableStateOf("Asha")
        var snippet by mutableStateOf("Hello")
        compose.setContent {
            Room(360.dp, 1f) {
                MessageRow(AvatarLook.Person(shownName), shownName, snippet, "9:12", {}, {}, unread = true)
            }
        }
        val row = compose.onNodeWithTag("component_message_row")
        val full = row.whole().height
        snippet = ""
        compose.waitForIdle()
        assertEquals("empty snippet", full, row.whole().height, 0f)
        shownName = " \n "
        compose.waitForIdle()
        assertEquals("blank name", full, row.whole().height, 0f)
        val said = row.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertEquals(listOf("Unread"), said)
    }
}
