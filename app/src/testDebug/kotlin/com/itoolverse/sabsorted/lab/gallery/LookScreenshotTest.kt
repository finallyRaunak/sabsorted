package com.itoolverse.sabsorted.lab.gallery

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class LookScreenshotTest {
    @Test
    fun colours() = GalleryShot().capture("colours") { ColourSamples() }

    @Test
    fun appIcon() = GalleryShot().capture("app-icon") { AppIconSamples(FakeIconSetting()) }

    @Test
    fun controls() =
        GalleryShot().capture("controls", ways = setOf("light", "dark")) {
            Panel { GalleryControls(GalleryChoices(), onChoose = {}) }
        }
}
