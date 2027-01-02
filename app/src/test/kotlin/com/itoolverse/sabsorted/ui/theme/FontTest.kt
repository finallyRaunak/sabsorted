package com.itoolverse.sabsorted.ui.theme

import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.ResourceFont
import com.itoolverse.sabsorted.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FontTest {
    @Test
    fun `each weight uses its own file`() {
        assertEquals(
            mapOf(
                400 to R.font.plex_devanagari_regular,
                500 to R.font.plex_devanagari_medium,
                600 to R.font.plex_devanagari_semibold,
            ),
            (PlexDevanagari as FontListFontFamily).fonts.associate { it.weight.weight to (it as ResourceFont).resId },
        )
    }

    @Test
    fun `the app's font files are the design's`() {
        mapOf("regular" to "Regular", "medium" to "Medium", "semibold" to "SemiBold").forEach { (app, design) ->
            assertArrayEquals(
                design,
                repositoryFile("design/fonts/IBMPlexSansDevanagari-$design.ttf").readBytes(),
                repositoryFile("app/src/main/res/font/plex_devanagari_$app.ttf").readBytes(),
            )
        }
    }
}
