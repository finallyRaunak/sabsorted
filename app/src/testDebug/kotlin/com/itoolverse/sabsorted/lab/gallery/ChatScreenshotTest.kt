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
class ChatScreenshotTest {
    @Test
    fun avatars() = GalleryShot().capture("avatars") { AvatarSamples() }

    @Test
    fun bubbles() = GalleryShot().capture("bubbles") { BubbleSamples() }

    @Test
    fun composer() = GalleryShot().capture("composer") { ComposerSamples() }
}
