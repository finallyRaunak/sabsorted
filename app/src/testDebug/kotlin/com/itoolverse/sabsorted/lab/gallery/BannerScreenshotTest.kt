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
class BannerScreenshotTest {
    @Test
    fun banners() = GalleryShot().capture("banners") { BannerSamples() }

    @Test
    fun senderCode() = GalleryShot().capture("sender-check") { SenderCodeSamples() }

    @Test
    fun progress() = GalleryShot().capture("progress") { ProgressSamples() }
}
