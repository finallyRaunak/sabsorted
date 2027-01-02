package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.appicon.AppIcon
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal class FakeIconSetting(
    private var chosen: AppIcon = AppIcon.BLUE,
) : IconSetting {
    val calls = mutableListOf<AppIcon>()

    override fun current() = chosen

    override fun choose(icon: AppIcon) {
        calls += icon
        chosen = icon
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class, qualifiers = "w360dp-h1600dp-xhdpi")
class AppIconSemanticsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun node(icon: AppIcon) = compose.onNodeWithTag("lab_gallery_icon_${icon.name.lowercase()}")

    @Test
    fun `choosing an icon switches once and marks it`() {
        val setting = FakeIconSetting()
        compose.setContent { SabSortedTheme { AppIconSamples(setting) } }
        node(AppIcon.BLUE).assertIsSelected().performClick()
        assertEquals("the chosen one is not switched again", emptyList<AppIcon>(), setting.calls)
        node(AppIcon.MINT).assertIsNotSelected().performClick()
        node(AppIcon.MINT).assertIsSelected().performClick()
        node(AppIcon.BLUE).assertIsNotSelected()
        assertEquals(listOf(AppIcon.MINT), setting.calls)
    }

    @Test
    fun `each icon is a radio button of full size, and the warning is there`() {
        compose.setContent { SabSortedTheme { AppIconSamples(FakeIconSetting(AppIcon.AMBER)) } }
        AppIcon.entries.forEach { node(it).assertRole(Role.RadioButton).assertTouchSize() }
        node(AppIcon.AMBER).assertIsSelected()
        compose.onNodeWithText(words(R.string.lab_gallery_icon_warning)).assertExists()
    }
}
