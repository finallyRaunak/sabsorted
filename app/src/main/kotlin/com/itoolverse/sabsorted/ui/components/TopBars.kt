package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.NameTightLineHeight
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

// The status bar, and at the sides a camera cutout or a navigation bar.
private val topBarInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)

/** An icon in a top bar, such as Call or the three dots. [label] is what a screen reader says. */
@Composable
fun TopBarAction(
    @DrawableRes icon: Int,
    label: String,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = IconButton(onClick = onClick, modifier = modifier.size(Size.touch).testTag(testTag)) {
    Icon(
        painter = painterResource(icon),
        contentDescription = label,
        modifier = Modifier.size(Size.icon),
        tint = MaterialTheme.colorScheme.onSurface,
    )
}

/** The title of a main tab. */
@Composable
fun MainTopBar(
    title: String,
    modifier: Modifier = Modifier,
    insets: WindowInsets = topBarInsets,
) = Text(
    text = title,
    modifier =
        modifier
            .bar(MaterialTheme.tones.page, insets, "component_top_bar_main")
            .padding(start = Space.s6, end = Space.s5, top = Space.s3, bottom = Space.s3)
            .semantics { heading() },
    color = MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.headlineMedium,
)

/** A page that goes back: the arrow, and the title under it. */
@Composable
fun BackTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    insets: WindowInsets = topBarInsets,
) = Column(
    modifier =
        modifier
            .bar(MaterialTheme.tones.page, insets, "component_top_bar_page")
            .padding(start = Space.s2, end = Space.s2, top = Space.s1, bottom = Space.s5),
    verticalArrangement = Arrangement.spacedBy(Space.s2),
) {
    Back(onBack)
    Text(
        text = title,
        modifier = Modifier.padding(start = Space.s4, end = Space.s4, top = Space.s3).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.headlineMedium,
    )
}

/**
 * The top of a chat. The picture and the name are one button, for the sender's details.
 * [about] is the line under the name: a sender code or the kind of number. [actions] are [TopBarAction]s.
 */
@Composable
fun ChatTopBar(
    avatar: AvatarLook,
    name: String,
    about: String,
    onBack: () -> Unit,
    onSender: () -> Unit,
    modifier: Modifier = Modifier,
    insets: WindowInsets = topBarInsets,
    actions: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier = modifier.bar(MaterialTheme.tones.bar, insets, "component_top_bar_chat").padding(Space.s1),
    horizontalArrangement = Arrangement.spacedBy(Space.s1),
    verticalAlignment = Alignment.CenterVertically,
) {
    Back(onBack)
    // A message or a contact may have given either, line breaks and all.
    val shownName = remember(name) { oneLine(name) }
    val shownAbout = remember(about) { oneLine(about) }
    Row(
        modifier =
            Modifier
                .weight(1f)
                .heightIn(min = Size.fab)
                .clip(MaterialTheme.shapes.medium)
                .testTag("component_top_bar_sender")
                .semantics { heading() }
                .clickable(
                    onClickLabel = stringResource(R.string.component_open_sender),
                    role = Role.Button,
                    onClick = onSender,
                )
                // Inside the clip: the name's box reaches a little above its line.
                .padding(vertical = Space.s1),
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(avatar)
        Column {
            Text(
                text = shownName,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.lineOf(NameTightLineHeight),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (shownAbout.isNotEmpty()) {
                Text(
                    text = shownAbout,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    actions()
}

/** In place of the top bar while messages are selected. */
@Composable
fun SelectTopBar(
    count: Int,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    insets: WindowInsets = topBarInsets,
) = Row(
    modifier =
        modifier
            .bar(MaterialTheme.colorScheme.surfaceContainerHighest, insets, "component_select_bar")
            .padding(horizontal = Space.s2, vertical = Space.s1),
    horizontalArrangement = Arrangement.spacedBy(Space.s2),
    verticalAlignment = Alignment.CenterVertically,
) {
    TopBarAction(
        icon = R.drawable.ic_x,
        label = stringResource(R.string.component_stop_selecting),
        testTag = "component_select_bar_stop",
        onClick = onStop,
    )
    Text(
        text = pluralStringResource(R.plurals.component_selected, count, count),
        modifier =
            Modifier.weight(1f).semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleLarge,
    )
}

// Takes a line of [height] while the text keeps the font's room: not TightLines, because a text with an ellipsis
// is clipped to its box, which would cut the marks off Hindi letters.
private fun Modifier.lineOf(height: TextUnit) =
    layout { measurable, constraints ->
        val text = measurable.measure(constraints)
        val line = minOf(height.roundToPx(), text.height)
        layout(text.width, line) { text.place(0, (line - text.height) / 2) }
    }

// The bar's colour goes up behind the status bar; what is on it starts below.
private fun Modifier.bar(
    colour: Color,
    insets: WindowInsets,
    tag: String,
) = fillMaxWidth().background(colour).windowInsetsPadding(insets).testTag(tag)

@Composable
private fun Back(onBack: () -> Unit) =
    TopBarAction(
        icon = R.drawable.ic_arrow_left,
        label = stringResource(R.string.component_back),
        testTag = "component_top_bar_back",
        onClick = onBack,
    )
