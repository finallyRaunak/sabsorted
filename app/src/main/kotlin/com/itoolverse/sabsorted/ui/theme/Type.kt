package com.itoolverse.sabsorted.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.itoolverse.sabsorted.R

/** IBM Plex Sans Devanagari, which covers Latin and Devanagari. */
val PlexDevanagari =
    FontFamily(
        Font(R.font.plex_devanagari_regular, FontWeight.Normal),
        Font(R.font.plex_devanagari_medium, FontWeight.Medium),
        Font(R.font.plex_devanagari_semibold, FontWeight.SemiBold),
    )

/** Bottom bar labels stop growing with the phone's text size here, so that they fit. */
const val NAV_TEXT_MAX_SCALE = 1.15f

/** The design's line height for running text, --line-body, as a share of the size. */
const val BODY_LINE = 1.5f

/** For a name on two lines, such as a settings row, in place of titleMedium's line height. */
val NameTightLineHeight = 21.sp

/**
 * Makes a line no taller than its line height, where the font's own room is more. Letters and marks then reach a
 * little outside, up to 7 px at normal size: what clips or scrolls must stand clear of that. Not for a text that can
 * end in an ellipsis: it is then clipped to its lines, and the marks are lost.
 */
val TightLines =
    LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both, LineHeightStyle.Mode.Tight)

// Material's styles with the font, so that the ones the design does not name have it too.
private val Base = Typography(fontFamily = PlexDevanagari)

// Line heights are the size times 1.3 or 1.5, rounded.
val SabSortedTypography =
    Base.copy(
        displayMedium = Base.displayMedium.sized(44.sp, FontWeight.SemiBold, 57.sp),
        headlineMedium = Base.headlineMedium.sized(28.sp, FontWeight.SemiBold, 36.sp).tight(),
        headlineSmall = Base.headlineSmall.sized(22.sp, FontWeight.SemiBold, 33.sp),
        titleLarge = Base.titleLarge.sized(20.sp, FontWeight.SemiBold, 26.sp).tight(),
        titleMedium = Base.titleMedium.sized(16.sp, FontWeight.Medium, 24.sp),
        bodyLarge = Base.bodyLarge.sized(16.sp, FontWeight.Normal, 24.sp),
        bodyMedium = Base.bodyMedium.sized(14.sp, FontWeight.Normal, 21.sp),
        bodySmall = Base.bodySmall.sized(13.sp, FontWeight.Normal, 20.sp),
        labelLarge = Base.labelLarge.sized(14.sp, FontWeight.SemiBold, 21.sp),
        labelMedium = Base.labelMedium.sized(12.sp, FontWeight.Normal, 18.sp),
    )

private fun TextStyle.tight() = copy(lineHeightStyle = TightLines)

private fun TextStyle.sized(
    size: TextUnit,
    weight: FontWeight,
    line: TextUnit,
) = copy(fontSize = size, fontWeight = weight, lineHeight = line, letterSpacing = 0.sp)
