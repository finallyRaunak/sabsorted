package com.itoolverse.sabsorted.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// WCAG 2.2, 1.4.3, for text of normal size.
private const val READABLE = 4.5f

private fun contrast(
    one: Color,
    other: Color,
): Float {
    val (lighter, darker) = listOf(one.luminance(), other.luminance()).sortedDescending()
    return (lighter + 0.05f) / (darker + 0.05f)
}

private class Look(
    val name: String,
    val scheme: ColorScheme,
    val tones: Tones,
    val dark: Boolean,
)

private val looks =
    ThemeColour.entries.flatMap { colour ->
        listOf("light" to (false to false), "dark" to (true to false), "black" to (true to true)).map { (mode, flags) ->
            val (dark, black) = flags
            val scheme = colourScheme(colour, dark, black)
            Look("$colour $mode", scheme, tonesFor(scheme, dark), dark)
        }
    }

// The dots are drawn without black, whatever the theme.
private fun ticks(look: Look): List<Triple<String, Color, Color>> =
    ThemeColour.entries.map { colour ->
        val dot = colourScheme(colour, look.dark, black = false).primary
        Triple("on-swatch on the $colour dot", look.tones.onSwatch, dot)
    }

// A coloured banner's words are its ink on its fill, and its buttons the same two or the other way round.
private fun banners(look: Look): List<Triple<String, Color, Color>> =
    with(look.scheme) {
        val coloured =
            mapOf(
                "information" to (onSecondaryContainer to secondaryContainer),
                "warning" to (look.tones.due.ink to look.tones.due.fill),
                "danger" to (look.tones.out.ink to look.tones.out.fill),
            )
        coloured.flatMap { (kind, colours) ->
            listOf(
                Triple("words on a $kind banner", colours.first, colours.second),
                Triple("a filled button on a $kind banner", colours.second, colours.first),
            )
        } +
            listOf(
                Triple("words on a plain banner", onSurface, look.tones.plainBanner),
                Triple("a button on a plain banner", primary, look.tones.plainBanner),
            )
    }

private fun pairs(look: Look): List<Triple<String, Color, Color>> =
    with(look.scheme) {
        val surfaces =
            mapOf(
                "surface" to surface,
                "surface-lowest" to surfaceContainerLowest,
                "surface-low" to surfaceContainerLow,
                "surface-container" to surfaceContainer,
                "surface-high" to surfaceContainerHigh,
                "surface-highest" to surfaceContainerHighest,
            )
        val onSurfaces =
            surfaces.flatMap { (name, surface) ->
                listOf(
                    Triple("on-surface on $name", onSurface, surface),
                    Triple("on-surface-variant on $name", onSurfaceVariant, surface),
                    Triple("primary on $name", primary, surface),
                    Triple("error on $name", error, surface),
                )
            }
        val tags =
            with(look.tones) {
                mapOf(
                    "out" to out,
                    "credit" to credit,
                    "due" to due,
                    "code" to code,
                    "order" to order,
                    "neutral" to neutral,
                    "warn" to warn,
                ).map { (name, tone) -> Triple("$name tag", tone.ink, tone.fill) }
            }
        val senders =
            look.tones.senders.mapIndexed { index, sender ->
                Triple("on-sender on sender ${index + 1}", look.tones.onSender, sender)
            }
        onSurfaces + tags + senders + ticks(look) + banners(look) +
            listOf(
                Triple("on-primary", onPrimary, primary),
                Triple("on-primary-container", onPrimaryContainer, primaryContainer),
                Triple("on-secondary", onSecondary, secondary),
                Triple("on-secondary-container", onSecondaryContainer, secondaryContainer),
                Triple("on-tertiary", onTertiary, tertiary),
                Triple("on-tertiary-container", onTertiaryContainer, tertiaryContainer),
                Triple("on-error", onError, error),
                Triple("on-error-container", onErrorContainer, errorContainer),
                Triple("on-surface-variant on secondary-container", onSurfaceVariant, secondaryContainer),
                Triple("primary on secondary-container", primary, secondaryContainer),
                Triple("error on primary-container", error, primaryContainer),
                Triple("inverse-on-surface on inverse-surface", inverseOnSurface, inverseSurface),
                Triple("inverse-primary on inverse-surface", inversePrimary, inverseSurface),
            )
    }

class ContrastTest {
    @Test
    fun `text is readable in five colours, light, dark and black`() {
        val unreadable =
            looks.flatMap { look ->
                pairs(look)
                    .map { (name, ink, fill) -> name to contrast(ink, fill) }
                    .filter { it.second < READABLE }
                    .map { "${look.name}: ${it.first} is ${it.second}" }
            }
        assertEquals("", unreadable.joinToString("\n"))
    }

    @Test
    fun `the measure can fail`() {
        assertEquals(21f, contrast(Color.Black, Color.White), 0.01f)
        looks.forEach {
            assertTrue(it.name, contrast(it.scheme.outline, it.scheme.surfaceContainerHighest) < READABLE)
        }
    }
}
