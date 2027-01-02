@file:Suppress("MatchingDeclarationName") // Named for the section it draws.

package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.appicon.AppIcon
import com.itoolverse.sabsorted.ui.appicon.AppIconChoice
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

/** What the section switches icons with, so that tests and pictures switch nothing. */
internal interface IconSetting {
    fun current(): AppIcon

    fun choose(icon: AppIcon)
}

@Composable
private fun phoneIconSetting(): IconSetting {
    val context = LocalContext.current
    return remember(context) {
        val choice = AppIconChoice(context)
        object : IconSetting {
            override fun current() = choice.current()

            override fun choose(icon: AppIcon) = choice.choose(icon)
        }
    }
}

// The corner of design/icon/icon.svg, 17 of its 72 units.
private const val OWN_CORNER = 17f / 72f

// An adaptive icon's layers are half as large again as the part that shows.
private const val LAYER = 1.5f

private val AppIcon.background: Int
    @ColorRes get() =
        when (this) {
            AppIcon.BLUE -> R.color.ic_launcher_background
            AppIcon.MINT -> R.color.ic_launcher_background_mint
            AppIcon.IRIS -> R.color.ic_launcher_background_iris
            AppIcon.ROSE -> R.color.ic_launcher_background_rose
            AppIcon.AMBER -> R.color.ic_launcher_background_amber
        }

private val AppIcon.words: Int
    @StringRes get() =
        when (this) {
            AppIcon.BLUE -> R.string.component_colour_blue
            AppIcon.MINT -> R.string.component_colour_mint
            AppIcon.IRIS -> R.string.component_colour_iris
            AppIcon.ROSE -> R.string.component_colour_rose
            AppIcon.AMBER -> R.string.component_colour_amber
        }

/** The icon in its shapes, and the choice of the one the launcher shows. */
@Composable
internal fun AppIconSamples(setting: IconSetting = phoneIconSetting()) =
    Panel {
        Words(R.string.lab_gallery_app_icon_about)
        Shapes()
        Captioned(R.string.lab_gallery_icon_choose) { Choices(setting) }
        Words(R.string.lab_gallery_icon_warning)
    }

@Composable
private fun Words(
    @StringRes words: Int,
) = Text(
    text = stringResource(words),
    modifier = Modifier.padding(horizontal = Space.s6),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun Shapes() =
    FlowRow(
        modifier = Modifier.padding(horizontal = Space.s6),
        horizontalArrangement = Arrangement.spacedBy(Space.s6),
        verticalArrangement = Arrangement.spacedBy(Space.s4),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        val blue = colorResource(R.color.ic_launcher_background)
        val size = Size.illustration
        Figure(R.string.lab_gallery_icon_full) { Launcher(blue, RoundedCornerShape(size * OWN_CORNER), size) }
        Figure(R.string.lab_gallery_icon_circle) { Launcher(blue, CircleShape, size) }
        Figure(R.string.lab_gallery_icon_rounded) { Launcher(blue, MaterialTheme.shapes.extraLarge, size) }
        Figure(R.string.lab_gallery_icon_one_colour) {
            Launcher(
                MaterialTheme.colorScheme.primaryContainer,
                CircleShape,
                size,
                R.drawable.ic_launcher_monochrome,
                // A phone with themed icons colours the one-colour layer too.
                ColorFilter.tint(MaterialTheme.colorScheme.onPrimaryContainer),
            )
        }
        Figure(R.string.lab_gallery_icon_small) {
            Launcher(blue, RoundedCornerShape(Size.touch * OWN_CORNER), Size.touch)
        }
    }

@Composable
private fun Figure(
    @StringRes caption: Int,
    icon: @Composable () -> Unit,
) = Column(
    modifier = Modifier.semantics(mergeDescendants = true) {},
    verticalArrangement = Arrangement.spacedBy(Space.s2),
) {
    icon()
    Text(
        text = stringResource(caption),
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun Launcher(
    background: Color,
    shape: Shape,
    size: Dp,
    @DrawableRes art: Int = R.drawable.ic_launcher_foreground,
    tint: ColorFilter? = null,
) = Box(Modifier.size(size).clip(shape).background(background), Alignment.Center) {
    Image(painterResource(art), contentDescription = null, Modifier.requiredSize(size * LAYER), colorFilter = tint)
}

@Composable
private fun Choices(setting: IconSetting) {
    var chosen by remember { mutableStateOf(setting.current()) }
    FlowRow(
        modifier = Modifier.fillMaxWidth().selectableGroup().padding(horizontal = Space.s3),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        AppIcon.entries.forEach { icon ->
            Column(
                modifier =
                    Modifier
                        .testTag("lab_gallery_icon_${icon.name.lowercase()}")
                        .selectable(selected = icon == chosen, role = Role.RadioButton) {
                            if (icon != chosen) {
                                setting.choose(icon)
                                chosen = setting.current()
                            }
                        }.widthIn(min = Size.fab)
                        .padding(horizontal = Space.s1),
                verticalArrangement = Arrangement.spacedBy(Space.s1),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Choice(icon, icon == chosen)
            }
        }
    }
}

// A ring and a tick, so that colour is not the only sign.
@Composable
private fun Choice(
    icon: AppIcon,
    chosen: Boolean,
) {
    val ring = if (chosen) Modifier.border(Space.s0, MaterialTheme.colorScheme.primary, CircleShape) else Modifier
    Box(Modifier.size(Size.fab).then(ring), Alignment.Center) {
        Launcher(colorResource(icon.background), CircleShape, Size.touch)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s0), verticalAlignment = Alignment.CenterVertically) {
        if (chosen) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(Size.iconSmall),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = stringResource(icon.words),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}
