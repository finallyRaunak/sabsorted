package com.itoolverse.sabsorted.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val BAR = 96
private const val KEYBOARD = 600

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h800dp-xhdpi")
class ChatInsetsScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var padded by mutableStateOf(false)

    private fun insets(
        keyboard: Int,
        bar: Int = BAR,
    ) {
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bar))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                    .build()
            ViewCompat.dispatchApplyWindowInsets(compose.activity.window.decorView, insets)
        }
        compose.waitForIdle()
    }

    private fun below(tag: String): Float {
        val screen = compose.onNodeWithTag("component_message_box").whole()
        return screen.bottom - compose.onNodeWithTag(tag).whole().bottom
    }

    @Test
    fun `the box stands above the keyboard or the navigation bar, whichever is higher, once`() {
        compose.setContent {
            SabSortedTheme {
                Box(
                    Modifier.fillMaxSize().then(if (padded) Modifier.imePadding() else Modifier),
                    Alignment.BottomStart,
                ) {
                    MessageBox(TextFieldState(), 1, {}, {}, {})
                }
            }
        }
        insets(keyboard = 0, bar = 0)
        val plain = below("component_message_box_send")
        insets(keyboard = 0)
        assertEquals(plain + BAR, below("component_message_box_send"), 1f)
        insets(keyboard = KEYBOARD)
        assertEquals(plain + KEYBOARD, below("component_message_box_send"), 1f)
        padded = true
        compose.waitForIdle()
        assertEquals("a parent took the keyboard already", plain, below("component_message_box_send"), 1f)
    }
}
