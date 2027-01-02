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
class SheetScreenshotTest {
    @Test
    fun sheets() = GalleryShot().capture("sheets") { SheetSamples() }

    @Test
    fun dialog() = GalleryShot().capture("dialog") { DialogSamples() }

    @Test
    fun menu() = GalleryShot().capture("menu") { MenuSamples() }

    @Test
    fun undoMessage() = GalleryShot().capture("snackbar") { UndoSamples() }
}
