package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Draws no picture: places that ask a component how wide it would like to be, or give it no limit at all.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class UnboundedWidthScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private enum class Place { WIDEST, NARROWEST, HEIGHT, SIDEWAYS }

    @Composable
    private fun In(
        place: Place,
        content: @Composable () -> Unit,
    ) {
        val modifier =
            when (place) {
                Place.WIDEST -> Modifier.width(IntrinsicSize.Max)
                Place.NARROWEST -> Modifier.width(IntrinsicSize.Min)
                Place.HEIGHT -> Modifier.height(IntrinsicSize.Min)
                Place.SIDEWAYS -> Modifier.horizontalScroll(rememberScrollState())
            }
        Box(modifier) { content() }
    }

    private fun shows(
        place: Place,
        tag: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { SabSortedTheme { In(place, content) } }
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertIsDisplayed()
    }

    @Composable
    private fun Row() =
        MessageRow(AvatarLook.Person("Asha"), "Asha", "Login code", "9:40", {}, {}, unread = true) {
            CodeButton("482915", false, {})
        }

    @Composable
    private fun Bubble() =
        MessageBubble("482915 is your code", "9:40", mine = false, below = { CodeButton("482915", false, {}) })

    @Composable
    private fun TaggedBubble() =
        MessageBubble("Hello", "9:40", mine = false, onWhy = {}, whyLabel = "Why?", tags = {
            Tag(TagKind.OFFER, "Offer")
        })

    @Composable
    private fun Write() = MessageBox(TextFieldState("Hi"), 1, {}, {}, {})

    @Test
    fun `a row as wide as it likes`() = shows(Place.WIDEST, "component_code_button") { Row() }

    @Test
    fun `a row as narrow as it likes`() = shows(Place.NARROWEST, "component_code_button") { Row() }

    @Test
    fun `a row as high as it needs`() = shows(Place.HEIGHT, "component_code_button") { Row() }

    // Its words share out a width, so with none they take none, as in any row of Compose. It must not end the app.
    @Test
    fun `a row scrolled sideways`() {
        compose.setContent { SabSortedTheme { In(Place.SIDEWAYS) { Row() } } }
        compose.onNodeWithTag("component_message_row").assertIsDisplayed()
    }

    @Test
    fun `a bubble with a code as wide as it likes`() = shows(Place.WIDEST, "component_code_button") { Bubble() }

    @Test
    fun `a bubble with a code as narrow as it likes`() = shows(Place.NARROWEST, "component_code_button") { Bubble() }

    @Test
    fun `a bubble with a why button as wide as it likes`() =
        shows(Place.WIDEST, "component_message_why") { TaggedBubble() }

    @Test
    fun `a code button scrolled sideways`() =
        shows(Place.SIDEWAYS, "component_code_button") { CodeButton("482915", false, {}) }

    @Test
    fun `a code button as high as it needs`() =
        shows(Place.HEIGHT, "component_code_button") { CodeButton("482915", false, {}) }

    @Test
    fun `a bubble with a code as high as it needs`() = shows(Place.HEIGHT, "component_code_button") { Bubble() }

    @Test
    fun `a bubble with a why button as high as it needs`() =
        shows(Place.HEIGHT, "component_message_why") { TaggedBubble() }

    @Test
    fun `a message box as high as it needs`() = shows(Place.HEIGHT, "component_message_box_add") { Write() }

    @Test
    fun `a message box scrolled sideways`() = shows(Place.SIDEWAYS, "component_message_box_add") { Write() }

    @Test
    fun `a message box as wide as it likes`() = shows(Place.WIDEST, "component_message_box_add") { Write() }

    @Test
    fun `even columns scrolled sideways`() =
        shows(Place.SIDEWAYS, "test_tile") {
            Column {
                SheetTiles(listOf(SheetTile(R.drawable.ic_tag, "Offers", "test_tile")), null, {})
                SenderCode("VM", "NILABK", MessageType.SERVICE)
            }
        }
}
