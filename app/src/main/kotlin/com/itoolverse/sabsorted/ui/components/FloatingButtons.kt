@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Ease
import com.itoolverse.sabsorted.ui.theme.Motion
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.motion
import kotlinx.coroutines.launch

/** A tab's main action, such as writing a message. */
class FloatingAction(
    @DrawableRes val icon: Int,
    val label: String,
    val testTag: String,
    val onClick: () -> Unit,
) {
    // By hand, not a data class: the text must not turn up in toString().
    override fun equals(other: Any?) =
        this === other ||
            (
                other is FloatingAction &&
                    icon == other.icon &&
                    label == other.label &&
                    testTag == other.testTag &&
                    onClick == other.onClick
            )

    override fun hashCode() = listOf(icon, label, testTag, onClick).hashCode()
}

/**
 * Search above the [main] action. While [list] moves, and for a moment after, a go to top button takes their place.
 * It brings its own margins: put it at the bottom end of the list's room. It stays clear of [insets]: where a
 * bottom bar under it has taken the navigation bar's room, consume that or pass only the sides.
 */
@Composable
fun FloatingButtons(
    list: LazyListState,
    onSearch: () -> Unit,
    main: FloatingAction?,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
) {
    val rule = remember(list) { GoTopRule() }
    val dragged = list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(rule) {
        rule.follow(
            snapshotFlow { ListMovement(list.isScrollInProgress, !list.canScrollBackward, dragged.value) },
        )
    }
    val shows by rule.shows.collectAsState()
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motion
    Box(modifier.windowInsetsPadding(insets).padding(Space.s4), contentAlignment = Alignment.BottomEnd) {
        Layer(shown = shows != GoTopRule.Shows.GO_TOP) { shown ->
            val takesTaps = shown && shows == GoTopRule.Shows.ACTIONS
            Column(
                verticalArrangement = Arrangement.spacedBy(Space.s3),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SearchButton(onClick = { if (takesTaps) onSearch() })
                main?.let { action -> MainButton(action, onClick = { if (takesTaps) action.onClick() }) }
            }
        }
        Layer(shown = shows == GoTopRule.Shows.GO_TOP) { shown ->
            GoTopButton(
                onClick = {
                    if (shown) {
                        rule.tapped()
                        scope.launch { list.goToTop(motion) }
                    }
                },
            )
        }
    }
}

// Buttons on their way out are still drawn, but nothing can reach them.
@Composable
private fun Layer(
    shown: Boolean,
    content: @Composable (shown: Boolean) -> Unit,
) {
    val motion = MaterialTheme.motion
    val rise = with(LocalDensity.current) { Space.s8.roundToPx() }
    val fade = tween<Float>(motion.quickMillis, easing = Ease)
    val slide = tween<IntOffset>(motion.standardMillis, easing = Ease)
    AnimatedVisibility(
        visible = shown,
        modifier = Modifier.zIndex(if (shown) 1f else 0f),
        enter = fadeIn(fade) + slideInVertically(slide) { rise },
        exit = fadeOut(fade) + slideOutVertically(slide) { rise },
    ) {
        val unreachable = Modifier.clearAndSetSemantics {}.focusProperties { canFocus = false }
        Box(if (shown) Modifier else unreachable) { content(shown) }
    }
}

@Composable
internal fun SearchButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = RoundAction(
    icon = R.drawable.ic_search,
    label = stringResource(R.string.component_search),
    onClick = onClick,
    container = MaterialTheme.colorScheme.primaryContainer,
    content = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier = modifier.testTag("component_fab_search"),
)

@Composable
internal fun MainButton(
    action: FloatingAction,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = action.onClick,
) = RoundAction(
    icon = action.icon,
    label = action.label,
    onClick = onClick,
    container = MaterialTheme.colorScheme.primary,
    content = MaterialTheme.colorScheme.onPrimary,
    modifier = modifier.testTag(action.testTag),
)

@Composable
internal fun GoTopButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = RoundAction(
    icon = R.drawable.ic_arrow_up,
    label = stringResource(R.string.component_go_to_top),
    onClick = onClick,
    container = MaterialTheme.colorScheme.inverseSurface,
    content = MaterialTheme.colorScheme.inverseOnSurface,
    modifier = modifier.testTag("component_fab_top"),
    shape = CircleShape,
)

@Composable
private fun RoundAction(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
) = FloatingActionButton(
    onClick = onClick,
    modifier = modifier.size(Size.fab),
    shape = shape,
    containerColor = container,
    contentColor = content,
) {
    Icon(painterResource(icon), contentDescription = label, Modifier.size(Size.icon))
}

// A lazy list cannot say how far away its start is, so it jumps to near it and moves the rest of the way.
private suspend fun LazyListState.goToTop(motion: Motion) {
    val near = layoutInfo.visibleItemsInfo.size
    if (motion.standardMillis > 0 && near > 0) {
        if (firstVisibleItemIndex > near) scrollToItem(near)
        val rows = layoutInfo.visibleItemsInfo
        val rowHeight = rows.sumOf { it.size }.toFloat() / rows.size + layoutInfo.mainAxisItemSpacing
        val away = firstVisibleItemIndex * rowHeight + firstVisibleItemScrollOffset
        animateScrollBy(-away, tween(motion.standardMillis, easing = Ease))
    }
    // Rows of different heights can leave a little over.
    scrollToItem(0)
}
