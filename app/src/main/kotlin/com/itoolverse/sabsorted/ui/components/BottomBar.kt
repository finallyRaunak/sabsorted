@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import com.itoolverse.sabsorted.ui.theme.Ease
import com.itoolverse.sabsorted.ui.theme.NAV_TEXT_MAX_SCALE
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.motion
import com.itoolverse.sabsorted.ui.theme.tones

/** One place in a bar. Remember the list of them: a new list is drawn again. */
class BarItem(
    @DrawableRes val icon: Int,
    val label: String,
    val testTag: String,
) {
    // By hand, not a data class: the text must not turn up in toString().
    override fun equals(other: Any?) =
        this === other ||
            (other is BarItem && icon == other.icon && label == other.label && testTag == other.testTag)

    override fun hashCode() = listOf(icon, label, testTag).hashCode()
}

/** The app's tabs. Tapping the open one again also calls [onOpen]. */
@Composable
fun BottomBar(
    items: List<BarItem>,
    open: Int,
    onOpen: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = Bar(modifier.testTag("component_bottom_bar"), Modifier.selectableGroup()) {
    items.forEachIndexed { index, item ->
        val isOpen = index == open
        BarEntry(
            item = item,
            open = isOpen,
            modifier =
                Modifier
                    .weight(1f)
                    .testTag(item.testTag)
                    .selectable(selected = isOpen, role = Role.Tab, onClick = { onOpen(index) }),
        )
    }
}

/** What can be done with the selected messages, shown in place of the bottom bar. */
@Composable
fun SelectionBar(
    items: List<BarItem>,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
) = Bar(modifier.testTag("component_selection_bar")) {
    items.forEachIndexed { index, item ->
        BarEntry(
            item = item,
            open = false,
            modifier =
                Modifier
                    .weight(1f)
                    .testTag(item.testTag)
                    .clickable(role = Role.Button, onClick = { onTap(index) }),
        )
    }
}

@Composable
private fun Bar(
    modifier: Modifier,
    rowModifier: Modifier = Modifier,
    entries: @Composable RowScope.() -> Unit,
) = Column(modifier.fillMaxWidth().background(MaterialTheme.tones.bar)) {
    HorizontalDivider()
    Row(
        modifier =
            rowModifier
                // Clear of the system bar and of a side cutout; the colour goes to the edges.
                .windowInsetsPadding(NavigationBarDefaults.windowInsets)
                .padding(start = Space.s1, end = Space.s1, top = Space.s2, bottom = Space.s3),
        content = entries,
    )
}

@Composable
private fun BarEntry(
    item: BarItem,
    open: Boolean,
    modifier: Modifier,
) {
    val colours = MaterialTheme.colorScheme
    val pill by animateColorAsState(
        targetValue = if (open) colours.primary else Color.Transparent,
        animationSpec = tween(MaterialTheme.motion.quickMillis, easing = Ease),
    )
    val density = LocalDensity.current
    Column(
        modifier = modifier.heightIn(min = Size.touch),
        verticalArrangement = Arrangement.spacedBy(Space.s0),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(Size.navPillWidth, Size.navPillHeight).background(pill, CircleShape), Alignment.Center) {
            Icon(
                painter = painterResource(item.icon),
                contentDescription = null,
                modifier = Modifier.size(Size.icon),
                tint = if (open) colours.onPrimary else colours.onSurfaceVariant,
            )
        }
        // Labels stop growing with the phone's text size, so that five of them fit.
        val capped = Density(density.density, minOf(density.fontScale, NAV_TEXT_MAX_SCALE))
        CompositionLocalProvider(LocalDensity provides capped) {
            Text(
                text = item.label,
                color = if (open) colours.onSurface else colours.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (open) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
