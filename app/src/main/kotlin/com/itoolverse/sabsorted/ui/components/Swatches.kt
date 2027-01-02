package com.itoolverse.sabsorted.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.ThemeColour
import com.itoolverse.sabsorted.ui.theme.colourScheme
import com.itoolverse.sabsorted.ui.theme.tones

// Halfway between black and white: a surface darker than this is a dark theme's. The theme has no name for it.
private const val HALF = 0.5f

// The design's ring: 3 dp wide, 3 dp clear of the dot.
private val RingWidth = Space.s1 - Space.s0 / 2
private val RingSize = Size.swatch + (RingWidth + RingWidth) * 2

@get:StringRes
private val ThemeColour.label: Int
    get() =
        when (this) {
            ThemeColour.BLUE -> R.string.component_colour_blue
            ThemeColour.MINT -> R.string.component_colour_mint
            ThemeColour.IRIS -> R.string.component_colour_iris
            ThemeColour.ROSE -> R.string.component_colour_rose
            ThemeColour.AMBER -> R.string.component_colour_amber
        }

/** The five colour choices, each a dot of its own colour whatever theme is on, and its name. */
@Composable
fun ColourSwatches(
    chosen: ThemeColour,
    onChoose: (ThemeColour) -> Unit,
    modifier: Modifier = Modifier,
) = FlowRow(
    modifier = modifier.fillMaxWidth().selectableGroup().padding(horizontal = Space.s3, vertical = Space.s4),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalArrangement = Arrangement.spacedBy(Space.s3),
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < HALF
    ThemeColour.entries.forEach { colour ->
        val dot = colourScheme(colour, dark, black = false).primary
        Column(
            modifier =
                Modifier
                    .testTag("component_swatch_${colour.name.lowercase()}")
                    .selectable(selected = colour == chosen, role = Role.RadioButton) { onChoose(colour) }
                    .widthIn(min = Size.fab)
                    // Long names at large text keep apart.
                    .padding(horizontal = Space.s1),
            verticalArrangement = Arrangement.spacedBy(Space.s2),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The ring of the chosen one stands clear of the dot, outside the room the dot takes.
            Box(Modifier.size(Size.swatch).background(dot, CircleShape), Alignment.Center) {
                if (colour == chosen) {
                    Box(Modifier.requiredSize(RingSize).border(RingWidth, dot, CircleShape))
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(Size.icon),
                        tint = MaterialTheme.tones.onSwatch,
                    )
                }
            }
            Text(
                text = stringResource(colour.label),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}
