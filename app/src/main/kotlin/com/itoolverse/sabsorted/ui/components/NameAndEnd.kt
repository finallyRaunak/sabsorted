package com.itoolverse.sabsorted.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/**
 * [name] with [end] after it on one line. The name always keeps at least half of the width: where [end] and the
 * [gap] need more than the other half, [end] goes under the name, at the end of its own line.
 * Each of the two is one element, and the width is bounded.
 */
@Composable
internal fun NameAndEnd(
    gap: Dp,
    modifier: Modifier = Modifier,
    name: @Composable () -> Unit,
    end: @Composable () -> Unit,
) = Layout(
    content = {
        name()
        end()
    },
    modifier = modifier,
) { (first, second), constraints ->
    val width = constraints.maxWidth
    val space = gap.roundToPx()
    val wanted = second.maxIntrinsicWidth(Constraints.Infinity)
    val beside = wanted + space <= width / 2
    val trailing = second.measure(Constraints(maxWidth = width))
    val nameWidth = if (beside) width - trailing.width - space else width
    val leading = first.measure(Constraints(minWidth = nameWidth, maxWidth = nameWidth))
    val height = if (beside) maxOf(leading.height, trailing.height) else leading.height + trailing.height
    // Rounded as a Row centres its children.
    val centred = { child: Int -> Alignment.CenterVertically.align(child, height) }
    layout(width, height) {
        leading.placeRelative(0, if (beside) centred(leading.height) else 0)
        trailing.placeRelative(width - trailing.width, if (beside) centred(trailing.height) else leading.height)
    }
}
