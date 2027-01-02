package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.NAV_TEXT_MAX_SCALE
import com.itoolverse.sabsorted.ui.theme.Space

// The names are the design's own, the same in every language.
private class Role(
    val name: String,
    val on: String,
    val fill: Color,
    val ink: Color,
)

@Composable
private fun roles(): List<Role> =
    with(MaterialTheme.colorScheme) {
        listOf(
            Role("primary", "on-primary", primary, onPrimary),
            Role("primary-container", "on-primary-container", primaryContainer, onPrimaryContainer),
            Role("secondary", "on-secondary", secondary, onSecondary),
            Role("secondary-container", "on-secondary-container", secondaryContainer, onSecondaryContainer),
            Role("tertiary", "on-tertiary", tertiary, onTertiary),
            Role("tertiary-container", "on-tertiary-container", tertiaryContainer, onTertiaryContainer),
            Role("error", "on-error", error, onError),
            Role("error-container", "on-error-container", errorContainer, onErrorContainer),
            Role("surface", "on-surface", surface, onSurface),
            Role("surface-lowest", "on-surface", surfaceContainerLowest, onSurface),
            Role("surface-low", "on-surface", surfaceContainerLow, onSurface),
            Role("surface-container", "on-surface", surfaceContainer, onSurface),
            Role("surface-high", "on-surface", surfaceContainerHigh, onSurface),
            Role("surface-highest", "on-surface-variant", surfaceContainerHighest, onSurfaceVariant),
            Role("inverse-surface", "inverse-on-surface", inverseSurface, inverseOnSurface),
            Role("inverse-surface", "inverse-primary", inverseSurface, inversePrimary),
        )
    }

/** Each Material role with the text colour made for it, as the theme has them now. */
@Composable
internal fun ColourSamples() =
    Panel {
        Text(
            text = stringResource(R.string.lab_gallery_colours_about),
            modifier = Modifier.padding(horizontal = Space.s6),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        // Large text does not fit two abreast: the longest name would break in the middle.
        val columns = if (LocalDensity.current.fontScale > NAV_TEXT_MAX_SCALE) 1 else 2
        Column(Modifier.padding(horizontal = Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s1)) {
            roles().chunked(columns).forEach { abreast ->
                Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(Space.s1)) {
                    abreast.forEach { Block(it, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
        }
    }

@Composable
private fun Block(
    role: Role,
    modifier: Modifier,
) = Column(
    modifier =
        modifier
            .testTag("lab_gallery_role_${role.on}")
            .semantics(mergeDescendants = true) {}
            .background(role.fill, MaterialTheme.shapes.small)
            .fillMaxWidth()
            .padding(horizontal = Space.s3, vertical = Space.s2),
) {
    Text(role.name, color = role.ink, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
    Text(role.on, color = role.ink, style = MaterialTheme.typography.bodySmall)
}
