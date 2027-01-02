package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

// How much of the text's width the two lines of a loading row take.
private const val SHORT_BONE = 0.45f
private const val LONG_BONE = 0.9f

/**
 * One sender in a list. One stop for a screen reader; a button in [below] is a stop of its own.
 * [below] holds at most a tag or a code.
 */
@Composable
fun MessageRow(
    avatar: AvatarLook,
    name: String,
    snippet: String,
    time: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    unread: Boolean = false,
    pinned: Boolean = false,
    muted: Boolean = false,
    selected: Boolean = false,
    below: (@Composable () -> Unit)? = null,
) {
    val colours = MaterialTheme.colorScheme
    val shownName = remember(name) { oneLine(name) }
    val shownSnippet = remember(snippet) { oneLine(snippet) }
    val longPress = if (selected) R.string.component_deselect else R.string.component_select
    Row(
        modifier =
            modifier
                .testTag("component_message_row")
                .fillMaxWidth()
                .then(if (selected) Modifier.background(colours.secondaryContainer) else Modifier)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = stringResource(longPress),
                ).semantics { if (selected) this.selected = true }
                .padding(horizontal = Space.s4, vertical = Space.s3),
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Avatar(avatar, selected = selected)
        Column(Modifier.weight(1f)) {
            NameLine(shownName, time, unread, pinned, muted)
            Text(
                text = shownSnippet,
                color = if (unread) colours.onSurface else colours.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (below != null) {
                FlowRow(
                    modifier = Modifier.padding(top = Space.s1),
                    horizontalArrangement = Arrangement.spacedBy(Space.s1),
                    verticalArrangement = Arrangement.spacedBy(Space.s1),
                ) {
                    below()
                }
            }
        }
    }
}

@Composable
private fun NameLine(
    name: String,
    time: String,
    unread: Boolean,
    pinned: Boolean,
    muted: Boolean,
) {
    val colours = MaterialTheme.colorScheme
    // The name's words carry what the dot and the icons show, so that they are said right after it.
    val states =
        listOfNotNull(
            stringResource(R.string.component_unread).takeIf { unread },
            stringResource(R.string.component_muted).takeIf { muted },
            stringResource(R.string.component_pinned).takeIf { pinned },
        )
    val said = (listOf(name).filter(String::isNotEmpty) + states).joinToString(", ")
    NameAndEnd(
        gap = Space.s2,
        name = {
            Text(
                text = name,
                modifier = Modifier.semantics { if (states.isNotEmpty()) contentDescription = said },
                color = colours.onSurface,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        end = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.s2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (muted) StateIcon(R.drawable.ic_bell_off)
                if (pinned) StateIcon(R.drawable.ic_pin)
                Text(
                    text = time,
                    // Measured after the icons and the dot, so that it cannot push them off.
                    modifier = Modifier.weight(1f, fill = false),
                    color = if (unread) colours.primary else colours.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
                if (unread) Box(Modifier.size(Size.dot).background(colours.primary, CircleShape))
            }
        },
    )
}

@Composable
private fun StateIcon(
    @DrawableRes icon: Int,
) = Icon(
    painter = painterResource(icon),
    contentDescription = null,
    modifier = Modifier.size(Size.iconSmall),
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** The shape of a row whose message is still being read. Nothing to say yet. */
@Composable
fun MessageRowLoading(modifier: Modifier = Modifier) {
    val fill = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = Space.s4, vertical = Space.s3)
                .clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Box(Modifier.size(Size.avatar).background(fill, CircleShape))
        Column(Modifier.weight(1f)) {
            listOf(SHORT_BONE, LONG_BONE).forEach { width ->
                Box(
                    Modifier
                        .padding(top = Space.s2)
                        .fillMaxWidth(width)
                        .height(Space.s3)
                        .background(fill, CircleShape),
                )
            }
        }
    }
}
