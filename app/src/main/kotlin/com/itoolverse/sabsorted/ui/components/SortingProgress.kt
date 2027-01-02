@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.BODY_LINE
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.TightLines
import com.itoolverse.sabsorted.ui.theme.motion
import java.text.NumberFormat

enum class SortingState { RUNNING, PAUSED, DONE }

// Where the still stand-in for a moving bar sits: in the middle third, so that it reads as no amount.
private const val STILL_PART = 3f

/** How full the bar is, or null when there is no telling. */
internal fun sortingFraction(
    done: Int,
    total: Int?,
    state: SortingState,
): Float? =
    when {
        state == SortingState.DONE || total == 0 -> 1f
        !isKnown(done, total) -> null
        else -> (done.toFloat() / total!!).coerceIn(0f, 1f)
    }

// A total that is missing, or that has already been passed, says nothing of how much is left.
private fun isKnown(
    done: Int,
    total: Int?,
) = total != null && total > 0 && done <= total

@Composable
private fun numbers(): NumberFormat = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0])

/** The card above the inbox while older messages are sorted. It is announced when it says it is done. */
@Composable
fun SortingCard(
    done: Int,
    total: Int?,
    state: SortingState,
    modifier: Modifier = Modifier,
    testTag: String = "component_sorting_card",
) {
    val colours = MaterialTheme.colorScheme
    val format = numbers()
    // Nothing to sort is sorting done.
    val shown = if (total == 0) SortingState.DONE else state
    val title =
        stringResource(
            when (shown) {
                SortingState.RUNNING -> R.string.component_sorting_title
                SortingState.PAUSED -> R.string.component_sorting_paused
                SortingState.DONE -> R.string.component_sorting_done
            },
        )
    val count =
        if (isKnown(done, total)) {
            stringResource(R.string.component_sorting_count, format.format(done), format.format(total))
        } else {
            null
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = Space.s2)
                .background(colours.primaryContainer, MaterialTheme.shapes.extraLarge)
                .padding(Space.s4)
                .testTag(testTag),
    ) {
        FlowRow(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = Space.s2)
                    .announcedWhenDone(shown),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                modifier = Modifier.padding(end = Space.s3),
                color = colours.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
            if (count != null) {
                Text(count, color = colours.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
            }
        }
        SortingBar(sortingFraction(done, total, shown), shown, colours.surfaceContainerLowest)
    }
}

/** The big count of the sorting page. It is announced when sorting ends, not while it counts. */
@Composable
fun SortingCount(
    done: Int,
    total: Int?,
    state: SortingState,
    modifier: Modifier = Modifier,
    testTag: String = "component_sorting_count",
) {
    val colours = MaterialTheme.colorScheme
    val format = numbers()
    val known = isKnown(done, total)
    val shown = if (total == 0) SortingState.DONE else state
    // A count of nothing out of who knows how many says nothing.
    val counted = known || done > 0 || shown == SortingState.DONE
    val words =
        when {
            shown == SortingState.DONE -> {
                pluralStringResource(R.plurals.component_sorted, done)
            }

            !counted -> {
                stringResource(R.string.component_sorting_title)
            }

            !known -> {
                stringResource(R.string.component_sorting_so_far)
            }

            shown == SortingState.PAUSED -> {
                pluralStringResource(R.plurals.component_sorting_of, total!!, format.format(total))
            }

            else -> {
                pluralStringResource(R.plurals.component_sorting_of_here, total!!, format.format(total))
            }
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(start = Space.s6, end = Space.s6, top = Space.s6, bottom = Space.s3)
                .testTag(testTag),
    ) {
        Column(Modifier.fillMaxWidth().announcedWhenDone(shown)) {
            if (counted) {
                val big = MaterialTheme.typography.displayMedium
                Text(
                    text = format.format(done),
                    color = colours.onSurface,
                    style = big.copy(lineHeightStyle = TightLines, fontFeatureSettings = "tnum"),
                )
            }
            Text(words, color = colours.onSurface, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(Space.s4))
        SortingBar(sortingFraction(done, total, shown), shown, colours.surfaceContainerHighest)
    }
}

// One node that is always there: only at the end does a change in it speak.
private fun Modifier.announcedWhenDone(state: SortingState) =
    semantics(mergeDescendants = true) {
        if (state == SortingState.DONE) liveRegion = LiveRegionMode.Polite
    }

@Composable
private fun SortingBar(
    fraction: Float?,
    state: SortingState,
    track: Color,
) {
    val label = stringResource(R.string.component_sorting_bar)
    val primary = MaterialTheme.colorScheme.primary
    val millis = MaterialTheme.motion.standardMillis
    // The track is drawn whole, under the filled part: Material leaves a notch between the two round ends.
    val bar =
        Modifier
            .fillMaxWidth()
            .height(Size.progress)
            .background(track, CircleShape)
            .testTag("component_sorting_bar")
            .semantics { contentDescription = label }
    when {
        fraction != null -> {
            val shown by animateFloatAsState(fraction, tween(millis, easing = LinearEasing), label = "sorting")
            Bar({ shown }, bar, primary)
        }

        state == SortingState.RUNNING && millis > 0 -> {
            LinearProgressIndicator(bar, primary, Color.Transparent, StrokeCap.Round, gapSize = Dp.Hairline)
        }

        else -> {
            Row(
                bar.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
            ) {
                Spacer(Modifier.weight(1f))
                Box(Modifier.weight(1f).height(Size.progress).background(primary, CircleShape))
                Spacer(Modifier.weight(STILL_PART - 2f))
            }
        }
    }
}

@Composable
private fun Bar(
    progress: () -> Float,
    modifier: Modifier,
    color: Color,
) = LinearProgressIndicator(
    progress = progress,
    modifier = modifier,
    color = color,
    trackColor = Color.Transparent,
    strokeCap = StrokeCap.Round,
    gapSize = Dp.Hairline,
    drawStopIndicator = {},
)

/** How many messages went to one place. Goes in a [GroupCard]. */
@Composable
fun TallyRow(
    @DrawableRes icon: Int,
    label: String,
    count: Int,
    modifier: Modifier = Modifier,
    testTag: String = "component_tally",
) = Row(
    modifier =
        modifier
            .fillMaxWidth()
            .testTag(testTag)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = Space.s4, vertical = Space.s3),
    horizontalArrangement = Arrangement.spacedBy(Space.s3),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colours = MaterialTheme.colorScheme
    Icon(painterResource(icon), contentDescription = null, Modifier.size(Size.icon), colours.primary)
    Text(label, Modifier.weight(1f), color = colours.onSurface, style = MaterialTheme.typography.titleMedium)
    val big = MaterialTheme.typography.titleLarge
    Text(
        text = numbers().format(count),
        color = colours.onSurface,
        style = big.copy(lineHeight = big.fontSize * BODY_LINE, fontFeatureSettings = "tnum"),
    )
}
