package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import org.robolectric.RuntimeEnvironment

/** The width of a panel in the design's component sheet. */
private val PANEL_WIDTH = 360.dp

private class Variant(
    val suffix: String,
    val qualifiers: String,
    val textScale: Float = 1f,
)

// Tall, so that no section is cut off: the picture is only as tall as the section.
private const val SCREEN = "w360dp-h4000dp"
private const val DENSITY = "xhdpi"

private val VARIANTS =
    listOf(
        Variant("light", "en-$SCREEN-notnight-$DENSITY"),
        Variant("dark", "en-$SCREEN-night-$DENSITY"),
        Variant("hindi-light", "hi-$SCREEN-notnight-$DENSITY"),
        Variant("hindi-large-dark", "hi-$SCREEN-night-$DENSITY", textScale = 2f),
    )

/** Draws a section of the gallery four ways, or those named, as gallery-<name>-<way>.png. */
class GalleryShot {
    private val options =
        RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.0001f))

    fun capture(
        name: String,
        ways: Set<String>? = null,
        content: @Composable () -> Unit,
    ) = VARIANTS.filter { ways == null || it.suffix in ways }.forEach {
        RuntimeEnvironment.setQualifiers(it.qualifiers)
        RuntimeEnvironment.setFontScale(it.textScale)
        captureRoboImage("gallery-$name-${it.suffix}.png", options) {
            SabSortedTheme { Box(Modifier.width(PANEL_WIDTH)) { content() } }
        }
    }
}
