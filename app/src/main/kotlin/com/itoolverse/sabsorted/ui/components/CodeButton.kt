package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

private const val HALF_OF_SIX = 3
private const val HALF_OF_EIGHT = 4

/** Six digits as 3 and 3, eight as 4 and 4. Anything else, and codes with letters, stay whole. */
internal fun groupCode(code: String): String {
    val grouped = (code.length == HALF_OF_SIX * 2 || code.length == HALF_OF_EIGHT * 2) && code.all(Char::isDigit)
    if (!grouped) return code
    return code.take(code.length / 2) + " " + code.drop(code.length / 2)
}

// Apart, or a screen reader says the groups as two large numbers.
internal fun spokenCode(code: String): String = code.toList().joinToString(" ")

/**
 * A code that still works. [onCopy] does the copying: nothing here touches the clipboard.
 * The code is never cut: see [CodeContent].
 * Under a message row's text, the design leaves [Space.s1] above it.
 */
@Composable
fun CodeButton(
    code: String,
    copied: Boolean,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tone = MaterialTheme.tones.code
    val copiedWord = stringResource(R.string.component_copied)
    val spoken = if (copied) copiedWord else stringResource(R.string.component_copy_code, spokenCode(code))
    Button(
        onClick = onCopy,
        modifier =
            modifier
                .testTag("component_code_button")
                .heightIn(min = Size.touch)
                .semantics {
                    contentDescription = spoken
                    if (copied) liveRegion = LiveRegionMode.Polite
                },
        shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.buttonColors(containerColor = tone.fill, contentColor = tone.ink),
        contentPadding = PaddingValues(horizontal = Space.s4),
    ) {
        CodeContent(groupCode(code), copiedWord, copied)
    }
}

/**
 * The word OTP, the code and an icon. When the room is short, in this order: the word goes, the code's text
 * shrinks as far as 14 sp at the normal text size, then it wraps between its groups, and the button grows.
 * The place for the code is as wide with "Copied" in it, so that the button does not move under the finger.
 * None of the words are for a screen reader: the button says it all in one go.
 */
@Composable
private fun CodeContent(
    code: String,
    copiedWord: String,
    copied: Boolean,
) {
    val codeStyle = MaterialTheme.typography.headlineSmall
    val measurer = rememberTextMeasurer()
    Layout(
        content = {
            Text(
                text = stringResource(R.string.component_code_label),
                modifier = Modifier.semantics { hideFromAccessibility() },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Whole(code, codeStyle)
            Whole(copiedWord, codeStyle)
            Icon(
                painter = painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_copy),
                contentDescription = null,
                modifier = Modifier.size(Size.iconMedium).testTag("component_code_icon"),
            )
        },
    ) { measurables, constraints ->
        // In the order of the content above.
        val gap = Space.s3.roundToPx()
        val label = measurables.first().measure(Constraints())
        val icon = measurables.last().measure(Constraints())
        // Asked only for a height, a part says that it is as wide as it may be: its width is asked apart.
        val labelWidth = measurables.first().maxIntrinsicWidth(Constraints.Infinity)
        val iconWidth = measurables.last().maxIntrinsicWidth(Constraints.Infinity)
        val wide = { text: String -> measurer.measure(text, codeStyle, softWrap = false, density = this).size.width }
        val natural = wide(code)
        val labelled = labelWidth + gap + natural + gap + iconWidth <= constraints.maxWidth
        val start = if (labelled) labelWidth + gap else 0
        // With no limit, in a sideways scroller or when asked how wide, the code takes what it needs.
        val room =
            if (constraints.hasBoundedWidth) {
                (constraints.maxWidth - start - gap - iconWidth).coerceAtLeast(0)
            } else {
                maxOf(natural, wide(copiedWord))
            }
        val digits = measurables[1].measure(Constraints(maxWidth = room))
        val said = measurables[2].measure(Constraints(maxWidth = room))
        val slot = minOf(maxOf(digits.width, said.width), room)
        val height = maxOf(label.height, digits.height, said.height, icon.height)
        // Rounded as a Row centres its children.
        val top = { child: Int -> Alignment.CenterVertically.align(child, height) }
        layout(start + slot + gap + icon.width, height) {
            if (labelled) label.placeRelative(0, top(label.height))
            val shown = if (copied) said else digits
            shown.placeRelative(start + (slot - shown.width) / 2, top(shown.height))
            icon.placeRelative(start + slot + gap, top(icon.height))
        }
    }
}

// A text that is shown whole whatever room it gets.
@Composable
private fun Whole(
    text: String,
    style: TextStyle,
) {
    // The line grows and shrinks with the letters.
    val line = (style.lineHeight.value / style.fontSize.value).em
    val smallest = MaterialTheme.typography.bodyMedium.fontSize.value.dp
    Text(
        text = text,
        modifier = Modifier.semantics { hideFromAccessibility() },
        style = style.copy(lineHeight = line),
        autoSize = WholeSize(style.fontSize, smallest),
    )
}

/**
 * The largest size at which the text is on one line, down to [smallest]; then broken at spaces at that size.
 * Only a group too long even for that is drawn smaller still: a code is never cut or broken inside a group.
 */
private data class WholeSize(
    val full: TextUnit,
    val smallest: Dp,
) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(
        constraints: Constraints,
        text: AnnotatedString,
    ): TextUnit {
        var size = full.toPx()
        val floor = minOf(smallest.toPx(), size)
        while (size > floor && !performLayout(constraints, text, size.toSp()).isWhole(constraints, lines = 1)) {
            size = maxOf(size - 1, floor)
        }
        while (size > 1 && !performLayout(constraints, text, size.toSp()).isWhole(constraints)) {
            size -= 1
        }
        return size.toSp()
    }

    private fun TextLayoutResult.isWhole(
        constraints: Constraints,
        lines: Int = Int.MAX_VALUE,
    ): Boolean {
        val text = layoutInput.text
        return lineCount <= lines &&
            !didOverflowHeight &&
            (0 until lineCount).all {
                getLineRight(it) - getLineLeft(it) <= constraints.maxWidth &&
                    (it == lineCount - 1 || text[getLineEnd(it) - 1] == ' ')
            }
    }
}
