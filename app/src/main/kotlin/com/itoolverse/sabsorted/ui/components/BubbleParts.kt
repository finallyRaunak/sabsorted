package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

@Composable
internal fun BubbleWhyButton(
    onClick: () -> Unit,
    label: String,
) = IconButton(onClick, Modifier.size(Size.touch).testTag("component_message_why")) {
    Icon(
        painter = painterResource(R.drawable.ic_info),
        contentDescription = label,
        modifier = Modifier.size(Size.iconMedium),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// Time and SIM, then the state. The state goes to a line of its own where both do not fit.
@Composable
internal fun BubbleFooter(
    time: String,
    sim: Int?,
    state: SendState?,
    colour: Color,
) {
    val style = MaterialTheme.typography.labelMedium
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.s1, Alignment.End),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (sim == null) time else stringResource(R.string.component_time_sim, time, sim),
            color = colour,
            style = style,
        )
        if (state != null) {
            // Both are bad news, in the error colour.
            val failed = state == SendState.FAILED || state == SendState.NOT_DELIVERED
            val tint = if (failed) MaterialTheme.colorScheme.error else colour
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.icon?.let { Icon(painterResource(it), null, Modifier.size(Size.iconSmall), tint) }
                Text(
                    text = stringResource(state.words),
                    color = tint,
                    style = style,
                )
            }
        }
    }
}

private val SendState.words: Int
    get() =
        when (this) {
            SendState.SENDING -> R.string.component_sending
            SendState.SENT -> R.string.component_sent
            SendState.DELIVERED -> R.string.component_delivered
            SendState.NOT_DELIVERED -> R.string.component_not_delivered
            SendState.FAILED -> R.string.component_not_sent
            SendState.UNKNOWN -> R.string.component_not_sure
        }

private val SendState.icon: Int?
    @DrawableRes get() =
        when (this) {
            SendState.SENDING -> R.drawable.ic_clock
            SendState.SENT -> R.drawable.ic_check
            SendState.DELIVERED -> R.drawable.ic_check_check
            SendState.NOT_DELIVERED -> R.drawable.ic_circle_alert
            SendState.FAILED -> null
            SendState.UNKNOWN -> R.drawable.ic_circle_question_mark
        }

@Composable
internal fun BubbleStateButton(
    state: SendState?,
    failedReason: String?,
    onRetry: (() -> Unit)?,
    onSendAgain: (() -> Unit)?,
    onUndo: (() -> Unit)?,
) {
    val colours = MaterialTheme.colorScheme
    when {
        state == SendState.FAILED && onRetry != null -> {
            val words =
                if (failedReason == null) {
                    stringResource(R.string.component_retry)
                } else {
                    stringResource(R.string.component_retry_reason, failedReason)
                }
            UnderButton(words, colours.error, onRetry, "component_message_retry", R.drawable.ic_refresh_cw)
        }

        state == SendState.UNKNOWN && onSendAgain != null -> {
            val words = stringResource(R.string.component_send_again)
            UnderButton(words, colours.primary, onSendAgain, "component_message_send_again")
        }

        state == SendState.SENDING && onUndo != null -> {
            val words = stringResource(R.string.component_undo)
            UnderButton(words, colours.primary, onUndo, "component_message_undo")
        }
    }
}

@Composable
private fun UnderButton(
    words: String,
    colour: Color,
    onClick: () -> Unit,
    tag: String,
    @DrawableRes icon: Int? = null,
) = Row(
    modifier =
        Modifier
            .testTag(tag)
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = Size.touch)
            .widthIn(min = Size.touch),
    horizontalArrangement = Arrangement.spacedBy(Space.s1, Alignment.End),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) Icon(painterResource(icon), null, Modifier.size(Size.iconMedium), colour)
    Text(
        text = words,
        modifier = Modifier.weight(1f, fill = false),
        color = colour,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
    )
}
