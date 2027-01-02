package com.itoolverse.sabsorted.ui.theme

import android.app.Application
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.WindowCompat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

// Draws no picture: only a running theme shows what it follows and provides. Named as a screenshot test so that
// it runs with the other Robolectric classes, which take seconds to start.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ThemeWiringScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var quick = -1
    private var standard = -1
    private var reads = 0

    @Test
    fun `animations switched off and on while open`() {
        compose.setContent { SabSortedTheme { ReadMotion() } }
        assertMotion(180, 240)
        animatorScale(0f)
        assertMotion(0, 0)
        animatorScale(1f)
        assertMotion(180, 240)
    }

    @Test
    fun `battery saver switched on and off while open`() {
        compose.setContent { SabSortedTheme { ReadMotion() } }
        assertMotion(180, 240)
        batterySaver(true)
        assertMotion(0, 0)
        batterySaver(false)
        assertMotion(180, 240)
    }

    @Test
    fun `dark mode gives the dark scheme and black the black page`() {
        var surface = Color.Unspecified
        var page = Color.Unspecified
        val black = mutableIntStateOf(0)
        compose.setContent {
            SabSortedTheme(mode = ThemeMode.DARK, black = black.intValue == 1) {
                surface = MaterialTheme.colorScheme.surface
                page = MaterialTheme.tones.page
            }
        }
        compose.waitForIdle()
        assertEquals(colourScheme(ThemeColour.BLUE, dark = true, black = false).surface, surface)
        black.intValue = 1
        compose.waitForIdle()
        assertEquals(Color.Black, page)
    }

    // Both modes are dark here, so the theme runs again and nothing that it provides changes.
    @Test
    @Config(qualifiers = "+night")
    fun `the theme running again leaves alone what only reads it`() {
        val mode = mutableStateOf(ThemeMode.DARK)
        var seen: ThemeMode? = null
        compose.setContent {
            val now = mode.value
            SideEffect { seen = now }
            SabSortedTheme(mode = now, black = true) { ReadTheme() }
        }
        compose.waitForIdle()
        mode.value = ThemeMode.SYSTEM
        compose.waitForIdle()
        assertEquals(ThemeMode.SYSTEM, seen)
        assertEquals(1, reads)
    }

    @Test
    fun `a theme inside another leaves the window's bars alone`() {
        compose.setContent {
            SabSortedTheme(mode = ThemeMode.LIGHT) {
                SabSortedTheme(mode = ThemeMode.DARK) {}
            }
        }
        compose.waitForIdle()
        val window = compose.activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        assertEquals("status bar", true, bars.isAppearanceLightStatusBars)
        assertEquals("navigation bar", true, bars.isAppearanceLightNavigationBars)
    }

    private fun lightBars(): List<Boolean> {
        compose.waitForIdle()
        val window = compose.activity.window
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        return listOf(bars.isAppearanceLightStatusBars, bars.isAppearanceLightNavigationBars)
    }

    @Test
    fun `the bars' icons follow the app's mode, not the phone's`() {
        val mode = mutableStateOf(ThemeMode.DARK)
        compose.setContent { SabSortedTheme(mode = mode.value) {} }
        assertEquals(listOf(false, false), lightBars())
        mode.value = ThemeMode.LIGHT
        assertEquals(listOf(true, true), lightBars())
    }

    @Test
    @Config(qualifiers = "+night")
    fun `on a dark phone a light app has dark icons on its bars`() {
        compose.setContent { SabSortedTheme(mode = ThemeMode.LIGHT) {} }
        assertEquals(listOf(true, true), lightBars())
    }

    // Android 8 and 9 give apps no dark switch.
    @Test
    @Config(sdk = [28])
    fun `battery saver turns the theme dark below Android 10`() {
        var surface = Color.Unspecified
        compose.setContent { SabSortedTheme { surface = MaterialTheme.colorScheme.surface } }
        batterySaver(true)
        compose.waitForIdle()
        assertEquals(colourScheme(ThemeColour.BLUE, dark = true, black = false).surface, surface)
    }

    @Composable
    private fun ReadMotion() {
        val motion = MaterialTheme.motion
        SideEffect {
            quick = motion.quickMillis
            standard = motion.standardMillis
        }
    }

    @Composable
    private fun ReadTheme() {
        MaterialTheme.colorScheme.primary
        MaterialTheme.tones.page
        MaterialTheme.motion.quickMillis
        SideEffect { reads++ }
    }

    private fun assertMotion(
        quickMillis: Int,
        standardMillis: Int,
    ) {
        compose.waitForIdle()
        assertEquals(quickMillis to standardMillis, quick to standard)
    }

    private fun animatorScale(scale: Float) {
        val resolver = compose.activity.contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
    }

    private fun batterySaver(on: Boolean) {
        shadowOf(compose.activity.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)
        compose.activity.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
    }
}
