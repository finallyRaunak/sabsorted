package com.itoolverse.sabsorted.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp

/** The first of [choices], most first, whose columns are each at least [widest] wide. The last one if none is. */
internal fun columnsThatFit(
    choices: List<Int>,
    widest: Int,
    width: Int,
    gap: Int,
): Int = choices.firstOrNull { (width - gap * (it - 1)) / it >= widest } ?: choices.last()

/**
 * Equal columns, as many of [choices] as keep every word whole: with large text there are fewer, never a word
 * broken in two. Cells of a row are equally high. With no limit to the width, it takes the most columns.
 */
@Composable
internal fun EvenColumns(
    choices: List<Int>,
    gap: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = Layout(content, modifier) { measurables, constraints ->
    val space = gap.roundToPx()
    val width =
        if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            val cell = measurables.maxOfOrNull { it.maxIntrinsicWidth(Constraints.Infinity) } ?: 0
            cell * choices.first() + space * (choices.first() - 1)
        }
    // The narrowest a text can be without breaking a word is its longest word.
    val widest = measurables.maxOfOrNull { it.minIntrinsicWidth(Constraints.Infinity) } ?: 0
    val columns = columnsThatFit(choices, widest, width, space)
    val cell = (width - space * (columns - 1)) / columns
    val rows =
        measurables.chunked(columns).map { row ->
            val height = row.maxOf { it.minIntrinsicHeight(cell) }
            row.map { it.measure(Constraints.fixed(cell, height)) }
        }
    val height = rows.sumOf { it.first().height } + space * (rows.size - 1).coerceAtLeast(0)
    layout(width, height.coerceAtLeast(0)) {
        var y = 0
        rows.forEach { row ->
            row.forEachIndexed { column, placeable -> placeable.placeRelative(column * (cell + space), y) }
            y += row.first().height + space
        }
    }
}
