package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme

/** The density of the test screen. With a text scale, large sizes grow less than small ones, as in the app. */
internal const val DENSITY = 2f

/** [content] in a room of [width], with the phone's text size at [textScale]. */
@Composable
internal fun Room(
    width: Dp,
    textScale: Float,
    content: @Composable () -> Unit,
) = SabSortedTheme {
    CompositionLocalProvider(LocalDensity provides Density(DENSITY, textScale)) {
        Box(Modifier.width(width)) { content() }
    }
}

// boundsInRoot is cut to what the parents show, which is what these tests are looking for.
internal val SemanticsNode.whole: Rect
    get() = size.toSize().toRect().translate(positionInRoot)

internal fun SemanticsNodeInteraction.whole(): Rect = fetchSemanticsNode().whole

internal fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
    return layouts.single()
}

/** What keeps a text from being read whole: empty when nothing does. */
internal fun SemanticsNodeInteraction.cuts(inside: Rect): List<String> {
    val layout = textLayout()
    val at = fetchSemanticsNode().positionInRoot
    val text = layout.layoutInput.text.text
    val last = layout.lineCount - 1
    val faults = mutableListOf<String>()
    if ((0..last).any(layout::isLineEllipsized)) faults += "ellipsis"
    val shown = layout.getLineEnd(last, visibleEnd = true)
    if (shown != text.length) faults += "only \"${text.take(shown)}\" laid out"
    if ((0 until last).any { text[layout.getLineEnd(it) - 1] != ' ' }) faults += "a line breaks inside a group"
    val outside =
        (0 until shown).filter { !text[it].isWhitespace() }.filterNot {
            inside.inflate(1f).containsAll(layout.getBoundingBox(it).translate(at))
        }
    if (outside.isNotEmpty()) faults += "\"${outside.joinToString("") { text[it].toString() }}\" outside"
    return faults
}

internal fun Rect.containsAll(other: Rect): Boolean =
    other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom
