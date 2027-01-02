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
class TagScreenshotTest {
    @Test
    fun tags() = GalleryShot().capture("tags") { TagSamples() }

    @Test
    fun delivery() = GalleryShot().capture("delivery") { DeliverySamples() }

    @Test
    fun code() = GalleryShot().capture("code") { CodeSamples() }
}
