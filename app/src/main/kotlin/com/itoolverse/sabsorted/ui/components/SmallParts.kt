package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

/** The day above the messages that came on it. */
@Composable
fun DateLabel(
    text: String,
    modifier: Modifier = Modifier,
) = Text(
    text = text,
    // Round ends on one line; on two, corners that the words stay inside.
    modifier =
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.extraLarge)
            .padding(horizontal = Space.s3, vertical = Space.s1),
    color = MaterialTheme.colorScheme.onSurface,
    style = MaterialTheme.typography.bodySmall,
    fontWeight = FontWeight.Medium,
    textAlign = TextAlign.Center,
)

/** Which of [count] pages is open. [on] counts from 0. */
@Composable
fun PageDots(
    count: Int,
    on: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val open = on.coerceIn(0, count - 1)
    val spoken = stringResource(R.string.component_page, open + 1, count)
    val colours = MaterialTheme.colorScheme
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = spoken }.padding(Space.s2),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        repeat(count) {
            val colour = if (it == open) colours.primary else colours.outline
            Box(Modifier.size(if (it == open) Space.s6 else Space.s2, Space.s2).background(colour, CircleShape))
        }
    }
}

/** [text] with the found words marked. Each range holds the indexes of its first and last character. */
@Composable
fun searchMatch(
    text: String,
    ranges: List<IntRange>,
): AnnotatedString {
    val mark = MaterialTheme.tones.due
    return highlighted(text, ranges, SpanStyle(color = mark.ink, background = mark.fill))
}

// Takes ranges in any order, overlapping or reaching outside the text.
internal fun highlighted(
    text: String,
    ranges: List<IntRange>,
    style: SpanStyle,
): AnnotatedString {
    val inside =
        ranges
            .map { maxOf(it.first, 0)..minOf(it.last, text.lastIndex) }
            .filterNot { it.isEmpty() }
            .sortedBy { it.first }
    val joined = mutableListOf<IntRange>()
    inside.forEach {
        val before = joined.lastOrNull()
        if (before != null && it.first <= before.last + 1) {
            joined[joined.lastIndex] = before.first..maxOf(before.last, it.last)
        } else {
            joined += it
        }
    }
    return AnnotatedString(text, joined.map { AnnotatedString.Range(style, it.first, it.last + 1) })
}
