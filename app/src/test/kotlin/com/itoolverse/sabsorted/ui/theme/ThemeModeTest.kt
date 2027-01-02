package com.itoolverse.sabsorted.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeModeTest {
    @Test
    fun `a chosen mode ignores the phone`() {
        listOf(28, 29).forEach { sdk ->
            assertEquals(false, isDark(ThemeMode.LIGHT, systemNight = true, batterySaver = true, sdk = sdk))
            assertEquals(true, isDark(ThemeMode.DARK, systemNight = false, batterySaver = false, sdk = sdk))
        }
    }

    @Test
    fun `same as phone follows Android's night mode`() {
        listOf(28, 29).forEach { sdk ->
            assertEquals(true, isDark(ThemeMode.SYSTEM, systemNight = true, batterySaver = false, sdk = sdk))
            assertEquals(false, isDark(ThemeMode.SYSTEM, systemNight = false, batterySaver = false, sdk = sdk))
        }
    }

    // Android 8 and 9 give apps no dark switch; from Android 10 battery saver changes the night mode itself.
    @Test
    fun `below Android 10 battery saver means dark`() {
        assertEquals(true, isDark(ThemeMode.SYSTEM, systemNight = false, batterySaver = true, sdk = 28))
        assertEquals(false, isDark(ThemeMode.SYSTEM, systemNight = false, batterySaver = true, sdk = 29))
    }
}
