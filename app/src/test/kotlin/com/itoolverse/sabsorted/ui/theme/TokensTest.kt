package com.itoolverse.sabsorted.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

private val MODES = listOf("light", "dark")

private val ROLES: Map<String, (ColorScheme) -> Color> =
    mapOf(
        "primary" to { it.primary },
        "on-primary" to { it.onPrimary },
        "primary-container" to { it.primaryContainer },
        "on-primary-container" to { it.onPrimaryContainer },
        "secondary" to { it.secondary },
        "on-secondary" to { it.onSecondary },
        "secondary-container" to { it.secondaryContainer },
        "on-secondary-container" to { it.onSecondaryContainer },
        "tertiary" to { it.tertiary },
        "on-tertiary" to { it.onTertiary },
        "tertiary-container" to { it.tertiaryContainer },
        "on-tertiary-container" to { it.onTertiaryContainer },
        "error" to { it.error },
        "on-error" to { it.onError },
        "error-container" to { it.errorContainer },
        "on-error-container" to { it.onErrorContainer },
        "surface" to { it.surface },
        "surface-lowest" to { it.surfaceContainerLowest },
        "surface-low" to { it.surfaceContainerLow },
        "surface-container" to { it.surfaceContainer },
        "surface-high" to { it.surfaceContainerHigh },
        "surface-highest" to { it.surfaceContainerHighest },
        "on-surface" to { it.onSurface },
        "on-surface-variant" to { it.onSurfaceVariant },
        "outline" to { it.outline },
        "outline-variant" to { it.outlineVariant },
        "inverse-surface" to { it.inverseSurface },
        "inverse-on-surface" to { it.inverseOnSurface },
        "inverse-primary" to { it.inversePrimary },
    )

// Tokens that Compose has no value for.
private val LEFT_OUT =
    mapOf(
        "--font" to "the CSS name of the family; the font files are resources",
        "--font-scale" to "imitates the phone's text size, which sp does",
        "--shadow" to "Material's own elevation draws shadows",
        "--size-switch-width" to "Material draws the switch",
        "--size-switch-height" to "Material draws the switch",
        "--size-key" to "the mockup's picture of a keyboard",
        "--size-line" to "no mockup uses it",
        "--shape-full" to "CircleShape",
    )

class TokensTest {
    private val css = TokensCss.load()

    @Test
    fun `colour roles are the tokens in all five colours, light and dark`() = checkColours(black = false)

    @Test
    fun `true black is dark with the black tokens`() = checkColours(black = true)

    @Test
    fun `tag, sender and swatch colours are the tokens`() = checkMeaningColours()

    @Test
    fun `places take the surface that the mockup draws`() = checkPlaces()

    // Seen before the first page is drawn, so it is the page's colour: no flash.
    @Test
    fun `the window starts in the page's colour`() {
        mapOf(
            "values" to css.colour("--color-surface-container", "blue", "light"),
            "values-night" to css.colour("--color-surface-lowest", "blue", "dark"),
        ).forEach { (folder, page) ->
            val text = File("src/main/res/$folder/colors.xml").readText()
            val written = Regex("""name="window_background">#([0-9A-Fa-f]{6})<""").find(text)!!.groupValues[1]
            assertEquals(folder, page, Color(0xFF000000 or written.toLong(16)))
        }
    }

    @Test
    fun `spacing, sizes and shapes are the tokens`() = checkDimensions()

    @Test
    fun `motion is the tokens`() = checkMotion()

    @Test
    fun `type styles are the tokens and the handoff's line heights`() = checkType()

    @Test
    fun `every token is checked or left out for a reason`() {
        checkColours(black = false)
        checkColours(black = true)
        checkMeaningColours()
        checkDimensions()
        checkMotion()
        checkType()
        assertEquals("Tokens that no check reads", emptySet<String>(), css.declared - css.read - LEFT_OUT.keys)
        assertEquals("Left out, but gone or checked", emptySet<String>(), LEFT_OUT.keys - (css.declared - css.read))
    }

    private fun checkColours(black: Boolean) {
        ThemeColour.entries.forEach { colour ->
            val name = colour.name.lowercase()
            MODES.forEach { mode ->
                // True black is a choice on top of dark; it does nothing to light.
                val isBlack = black && mode == "dark"
                val scheme = colourScheme(colour, dark = mode == "dark", black = black)
                val where = "$name $mode" + if (isBlack) " black" else ""

                fun token(token: String) = css.colour(token, name, mode, isBlack)
                ROLES.forEach { (role, get) ->
                    assertEquals("--color-$role, $where", token("--color-$role"), get(scheme))
                }
                assertEquals("background, $where", token("--color-surface"), scheme.background)
                assertEquals("onBackground, $where", token("--color-on-surface"), scheme.onBackground)
                assertEquals("surfaceTint, $where", token("--color-primary"), scheme.surfaceTint)
                assertEquals("surfaceVariant, $where", token("--color-surface-highest"), scheme.surfaceVariant)
                val dim = if (mode == "dark") "--color-surface" else "--color-surface-highest"
                val bright = if (mode == "dark") "--color-surface-highest" else "--color-surface"
                assertEquals("surfaceDim, $where", token(dim), scheme.surfaceDim)
                assertEquals("surfaceBright, $where", token(bright), scheme.surfaceBright)
                assertEquals("--scrim, $where", token("--scrim"), scheme.scrim)
            }
        }
    }

    private fun checkMeaningColours() {
        ThemeColour.entries.forEach { colour ->
            val name = colour.name.lowercase()
            MODES.forEach { mode ->
                val tones = tonesFor(colourScheme(colour, mode == "dark", black = false), mode == "dark")

                fun token(token: String) = css.colour(token, name, mode)
                mapOf(
                    "out" to tones.out,
                    "in" to tones.credit,
                    "due" to tones.due,
                    "code" to tones.code,
                    "order" to tones.order,
                    "neutral" to tones.neutral,
                    "warn" to tones.warn,
                ).forEach { (tag, tone) ->
                    assertEquals("--tag-$tag, $mode", token("--tag-$tag"), tone.fill)
                    assertEquals("--on-tag-$tag, $mode", token("--on-tag-$tag"), tone.ink)
                }
                assertEquals(5, tones.senders.size)
                tones.senders.forEachIndexed { index, sender ->
                    assertEquals("--sender-${index + 1}, $mode", token("--sender-${index + 1}"), sender)
                }
                assertEquals("--on-sender, $mode", token("--on-sender"), tones.onSender)
                // A swatch is the colour picker's dot: each choice's primary, with its own tick colour.
                val dot = colourScheme(colour, mode == "dark", black = false).primary
                assertEquals("swatch $name $mode", css.swatch("--color-primary", name, mode), dot)
                assertEquals("swatch tick $name $mode", css.swatch("--color-on-primary", name, mode), tones.onSwatch)
            }
        }
    }

    private fun checkPlaces() {
        ThemeColour.entries.forEach { colour ->
            listOf("light", "dark", "black").forEach { mode ->
                val dark = mode != "light"
                val scheme = colourScheme(colour, dark, black = mode == "black")
                val tones = tonesFor(scheme, dark)

                fun check(
                    place: String,
                    drawn: Color,
                    light: Color,
                    inDark: Color,
                ) = assertEquals("$place, $colour $mode", if (dark) inDark else light, drawn)
                with(scheme) {
                    check("page", tones.page, surfaceContainer, surfaceContainerLowest)
                    check("card", tones.card, surfaceContainerLowest, surfaceContainerLow)
                    check("bar", tones.bar, surfaceContainerLowest, surfaceContainer)
                    check("sheet", tones.sheet, surfaceContainerLow, surfaceContainer)
                    check("bubble", tones.bubble, surfaceContainerLowest, surfaceContainerHigh)
                    check("field", tones.field, surfaceContainerLowest, surfaceContainerLow)
                    check("plainBanner", tones.plainBanner, surfaceContainerLowest, surfaceContainerHigh)
                }
            }
        }
    }

    private fun checkDimensions() {
        mapOf(
            "--space-0" to Space.s0,
            "--space-1" to Space.s1,
            "--space-2" to Space.s2,
            "--space-3" to Space.s3,
            "--space-4" to Space.s4,
            "--space-5" to Space.s5,
            "--space-6" to Space.s6,
            "--space-8" to Space.s8,
            "--space-12" to Space.s12,
            "--size-touch" to Size.touch,
            "--size-fab" to Size.fab,
            "--size-avatar" to Size.avatar,
            "--size-icon" to Size.icon,
            "--size-icon-small" to Size.iconSmall,
            "--size-icon-medium" to Size.iconMedium,
            "--size-nav-pill" to Size.navPillWidth,
            "--size-nav-pill-height" to Size.navPillHeight,
            "--size-dot" to Size.dot,
            "--size-swatch" to Size.swatch,
            "--size-illustration" to Size.illustration,
            "--size-stroke" to Size.stroke,
            "--size-list-end" to Size.listEnd,
            "--size-progress" to Size.progress,
            "--size-bubble" to Size.bubble,
            "--size-picture" to Size.picture,
            "--size-hero" to Size.hero,
        ).forEach { (token, size) -> assertEquals(token, css.number(token).dp, size) }
        mapOf(
            "--shape-small" to SabSortedShapes.small,
            "--shape-medium" to SabSortedShapes.medium,
            "--shape-large" to SabSortedShapes.large,
            "--shape-xl" to SabSortedShapes.extraLarge,
        ).forEach { (token, shape) -> assertEquals(token, RoundedCornerShape(css.number(token).dp), shape) }
    }

    private fun checkMotion() {
        val motion = motionFor(animatorScale = 1f, batterySaver = false)
        assertEquals("--motion-quick", css.number("--motion-quick").toInt(), motion.quickMillis)
        assertEquals("--motion-standard", css.number("--motion-standard").toInt(), motion.standardMillis)
        val points = css.numbers("--ease")
        assertEquals("--ease", CubicBezierEasing(points[0], points[1], points[2], points[3]), Ease)
    }

    private fun checkType() {
        val regular = css.number("--weight-regular").toInt()
        val medium = css.number("--weight-medium").toInt()
        val bold = css.number("--weight-bold").toInt()
        val tight = css.number("--line-tight")
        val body = css.number("--line-body")
        assertEquals(
            "--weight-*",
            listOf(regular, medium, bold),
            (PlexDevanagari as FontListFontFamily).fonts.map { it.weight.weight },
        )

        fun check(
            style: String,
            text: TextStyle,
            token: String,
            weight: Int,
            line: Float,
        ) {
            val size = css.number(token)
            assertEquals("$token, $style size", size.sp, text.fontSize)
            assertEquals("$style weight", weight, text.fontWeight?.weight)
            assertEquals("$style line height", (size * line).roundToInt().sp, text.lineHeight)
            assertEquals("$style letter spacing", 0.sp, text.letterSpacing)
        }
        with(SabSortedTypography) {
            check("displayMedium", displayMedium, "--text-display", bold, tight)
            check("headlineMedium", headlineMedium, "--text-headline", bold, tight)
            check("headlineSmall", headlineSmall, "--text-code", bold, body)
            check("titleLarge", titleLarge, "--text-title", bold, tight)
            check("titleMedium", titleMedium, "--text-name", medium, body)
            check("bodyMedium", bodyMedium, "--text-body", regular, body)
            check("bodySmall", bodySmall, "--text-label", regular, body)
            check("labelMedium", labelMedium, "--text-nav", regular, body)
            check("bodyLarge", bodyLarge, "--text-name", regular, body)
            check("labelLarge", labelLarge, "--text-body", bold, body)
            val twoLines = (css.number("--text-name") * tight).roundToInt().sp
            assertEquals("a name on two lines", twoLines, NameTightLineHeight)
            listOf(
                displayLarge,
                displayMedium,
                displaySmall,
                headlineLarge,
                headlineMedium,
                headlineSmall,
                titleLarge,
                titleMedium,
                titleSmall,
                bodyLarge,
                bodyMedium,
                bodySmall,
                labelLarge,
                labelMedium,
                labelSmall,
            ).forEach { assertEquals("font of every style", PlexDevanagari, it.fontFamily) }
        }
        assertEquals("--text-nav cap", css.numbers("--text-nav").last(), NAV_TEXT_MAX_SCALE)
    }
}
