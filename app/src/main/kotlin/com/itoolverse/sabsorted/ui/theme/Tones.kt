package com.itoolverse.sabsorted.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** A tag's background and the colour of its icon and words. */
@Immutable
class Tone(
    val fill: Color,
    val ink: Color,
)

/** What money, dates and codes look like. The same in all five colours. */
@Immutable
@Suppress("LongParameterList")
internal class TagColours(
    val out: Tone,
    val credit: Tone,
    val due: Tone,
    val code: Tone,
    val order: Tone,
    val neutral: Tone,
    val warn: Tone,
)

/** The colours that Material has no role for. */
@Immutable
@Suppress("LongParameterList") // One value for each colour that the design names.
class Tones(
    val out: Tone,
    val credit: Tone,
    val due: Tone,
    val code: Tone,
    val order: Tone,
    val neutral: Tone,
    val warn: Tone,
    val senders: List<Color>,
    val onSender: Color,
    val onSwatch: Color,
    // Surfaces that the design takes from another token in dark than in light.
    val page: Color,
    val card: Color,
    val bar: Color,
    val sheet: Color,
    val bubble: Color,
    val field: Color,
    val plainBanner: Color,
)

internal fun tonesFor(
    scheme: ColorScheme,
    dark: Boolean,
): Tones {
    val tags = if (dark) TagDark else TagLight
    return Tones(
        out = tags.out,
        credit = tags.credit,
        due = tags.due,
        code = tags.code,
        order = tags.order,
        neutral = tags.neutral,
        warn = tags.warn,
        senders = SenderColours,
        onSender = OnSender,
        onSwatch = if (dark) OnSwatchDark else OnSwatchLight,
        page = if (dark) scheme.surfaceContainerLowest else scheme.surfaceContainer,
        card = if (dark) scheme.surfaceContainerLow else scheme.surfaceContainerLowest,
        bar = if (dark) scheme.surfaceContainer else scheme.surfaceContainerLowest,
        sheet = if (dark) scheme.surfaceContainer else scheme.surfaceContainerLow,
        bubble = if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
        field = if (dark) scheme.surfaceContainerLow else scheme.surfaceContainerLowest,
        plainBanner = if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLowest,
    )
}

val LocalTones = staticCompositionLocalOf<Tones> { error("SabSortedTheme is missing") }

val MaterialTheme.tones: Tones
    @Composable @ReadOnlyComposable
    get() = LocalTones.current
