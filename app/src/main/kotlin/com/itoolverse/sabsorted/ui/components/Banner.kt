@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.itoolverse.sabsorted.ui.theme.NameTightLineHeight
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.TightLines
import com.itoolverse.sabsorted.ui.theme.tones

enum class BannerKind { INFO, PLAIN, WARNING, DANGER }

private class BannerColours(
    val fill: Color,
    val ink: Color,
    val icon: Color = ink,
)

@Composable
private fun coloursOf(kind: BannerKind): BannerColours {
    val scheme = MaterialTheme.colorScheme
    val tones = MaterialTheme.tones
    return when (kind) {
        BannerKind.INFO -> BannerColours(scheme.secondaryContainer, scheme.onSecondaryContainer)
        BannerKind.PLAIN -> BannerColours(tones.plainBanner, scheme.onSurface, scheme.primary)
        BannerKind.WARNING -> BannerColours(tones.due.fill, tones.due.ink)
        BannerKind.DANGER -> BannerColours(tones.out.fill, tones.out.ink)
    }
}

/**
 * Something to know, in words and with an icon. [actions] are buttons of the design, which take the banner's
 * colours. It brings its own margin.
 */
@Composable
fun Banner(
    kind: BannerKind,
    @DrawableRes icon: Int,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    testTag: String = "component_banner",
    actions: (@Composable () -> Unit)? = null,
) {
    val colours = coloursOf(kind)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(Space.s2)
                .background(colours.fill, MaterialTheme.shapes.large)
                .padding(Space.s4)
                .testTag(testTag),
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(Size.icon), colours.icon)
        Column(Modifier.weight(1f)) {
            Column(
                modifier = Modifier.semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(Space.s1),
            ) {
                Text(
                    text = title,
                    color = colours.ink,
                    // No ellipsis here, so the lines can be as low as the design draws them.
                    style =
                        MaterialTheme.typography.titleMedium.copy(
                            lineHeight = NameTightLineHeight,
                            lineHeightStyle = TightLines,
                        ),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(text, color = colours.ink, style = MaterialTheme.typography.bodyMedium)
            }
            if (actions != null) {
                FlowRow(
                    modifier = Modifier.padding(top = Space.s3),
                    horizontalArrangement = Arrangement.spacedBy(Space.s2),
                    verticalArrangement = Arrangement.spacedBy(Space.s2),
                ) {
                    ActionColours(kind, colours, actions)
                }
            }
        }
    }
}

// The design's buttons draw with the primary colour; on a coloured banner that is the banner's own ink.
@Composable
private fun ActionColours(
    kind: BannerKind,
    colours: BannerColours,
    actions: @Composable () -> Unit,
) {
    if (kind == BannerKind.PLAIN) {
        actions()
    } else {
        val scheme = MaterialTheme.colorScheme.copy(primary = colours.ink, onPrimary = colours.fill)
        MaterialTheme(colorScheme = scheme, content = actions)
    }
}
