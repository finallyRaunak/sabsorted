@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

enum class SendState { SENDING, SENT, DELIVERED, FAILED, UNKNOWN }

/** A link in a message, from [start] to before [end]. [off] for a dangerous one, which cannot be tapped. */
class MessageLink(
    val start: Int,
    val end: Int,
    val off: Boolean = false,
) {
    override fun equals(other: Any?) =
        other is MessageLink && other.start == start && other.end == end && other.off == off

    override fun hashCode() = listOf(start, end, off).hashCode()
}

private fun MessageLink.fits(text: String) = start >= 0 && end <= text.length && start < end

/** The text for a screen reader: [switchedOff] goes before each link that cannot be tapped. */
internal fun spokenMessage(
    text: String,
    links: List<MessageLink>,
    switchedOff: String,
): String =
    links
        .filter { it.off && it.fits(text) }
        .sortedByDescending { it.start }
        .fold(text) { spoken, link -> spoken.substring(0, link.start) + "$switchedOff " + spoken.substring(link.start) }

/**
 * One message of a chat. Its own text is shown whole. To a screen reader it is one stop: who, text, time and SIM,
 * state. Buttons in it and under it are stops of their own.
 *
 * [mine] is a message from this phone; for any other, [sender] is spoken. [sim] is shown where it is given.
 * Holding it calls [onLongClick]. Each button under it needs its state and its own event: [onUndo] while sending,
 * [onRetry] after a failure, [onSendAgain] when it is not known whether it went. Nothing is ever sent by this
 * composable itself, and [onSendAgain] must warn that the message may have arrived before it sends.
 * [below] follows the text, such as a code to copy; [tags] follow that, with a "why" button where [onWhy] is given.
 */
@Composable
@Suppress("LongParameterList")
fun MessageBubble(
    text: String,
    time: String,
    mine: Boolean,
    modifier: Modifier = Modifier,
    sender: String = "",
    sim: Int? = null,
    state: SendState? = null,
    failedReason: String? = null,
    links: List<MessageLink> = emptyList(),
    onLink: (MessageLink) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onSendAgain: (() -> Unit)? = null,
    onUndo: (() -> Unit)? = null,
    onWhy: (() -> Unit)? = null,
    whyLabel: String = "",
    picture: (@Composable () -> Unit)? = null,
    below: (@Composable () -> Unit)? = null,
    tags: (@Composable () -> Unit)? = null,
) = Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(Space.s2),
    horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
) {
    val colours = MaterialTheme.colorScheme
    val ink = if (mine) colours.onPrimaryContainer else colours.onSurface
    val who = if (mine) stringResource(R.string.component_you) else sender
    // For what the slots write without a colour of their own.
    CompositionLocalProvider(LocalContentColor provides ink) {
        BubbleLayout(
            modifier =
                Modifier
                    .widthIn(max = Size.bubble)
                    .clip(bubbleShape(mine))
                    .background(if (mine) colours.primaryContainer else MaterialTheme.tones.bubble)
                    .testTag("component_message_bubble")
                    .semantics(mergeDescendants = true) { contentDescription = who }
                    .holdable(onLongClick)
                    .padding(horizontal = Space.s4, vertical = Space.s2),
            main = {
                Column {
                    if (picture != null) Picture(picture)
                    if (text.isNotBlank()) {
                        MessageText(text, links, onLink, ink)
                    } else if (picture == null) {
                        Text(
                            text = stringResource(R.string.component_message_empty),
                            color = if (mine) ink else colours.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    below?.invoke()
                }
            },
            tags = tags,
            why = onWhy?.let { { BubbleWhyButton(it, whyLabel) } },
            footer = { BubbleFooter(time, sim, state, if (mine) ink else colours.onSurfaceVariant) },
        )
    }
    BubbleStateButton(state, failedReason, onRetry, onSendAgain, onUndo)
}

@Composable
private fun bubbleShape(mine: Boolean) =
    CornerSize(Space.s1).let {
        if (mine) {
            MaterialTheme.shapes.large.copy(bottomEnd = it)
        } else {
            MaterialTheme.shapes.large.copy(bottomStart = it)
        }
    }

// Not combinedClickable: a bubble has no tap of its own, and would be announced as if it had one.
@Composable
private fun Modifier.holdable(onLongClick: (() -> Unit)?): Modifier {
    if (onLongClick == null) return this
    val hold by rememberUpdatedState(onLongClick)
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.component_message_options)
    return semantics {
        onLongClick(label) {
            hold()
            true
        }
    }.pointerInput(Unit) {
        detectTapGestures(
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                hold()
            },
        )
    }
}

@Composable
private fun Picture(content: @Composable () -> Unit) =
    Box(
        Modifier
            .padding(vertical = Space.s1)
            .fillMaxWidth()
            .height(Size.picture)
            .clip(MaterialTheme.shapes.medium),
        propagateMinConstraints = true,
    ) {
        content()
    }

@Composable
private fun MessageText(
    text: String,
    links: List<MessageLink>,
    onLink: (MessageLink) -> Unit,
    colour: Color,
) {
    val spoken = spokenMessage(text, links, stringResource(R.string.component_link_off))
    Text(
        text = linked(text, links, onLink),
        modifier = if (spoken == text) Modifier else Modifier.semantics { contentDescription = spoken },
        color = colour,
        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
    )
}

private fun linked(
    text: String,
    links: List<MessageLink>,
    onLink: (MessageLink) -> Unit,
): AnnotatedString =
    buildAnnotatedString {
        append(text)
        links.filter { it.fits(text) }.forEach { link ->
            if (link.off) {
                addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), link.start, link.end)
            } else {
                val styles = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
                val annotation = LinkAnnotation.Clickable("link", styles) { onLink(link) }
                addLink(annotation, link.start, link.end)
            }
        }
    }

private enum class Part { MAIN, TAGS, WHY, FOOTER }

/**
 * The parts of a bubble, one under another. It is as wide as the widest of them; the footer ends at that edge,
 * and the "why" button reaches into the padding beside the tags, as the design draws it.
 */
@Composable
private fun BubbleLayout(
    main: @Composable () -> Unit,
    tags: (@Composable () -> Unit)?,
    why: (@Composable () -> Unit)?,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = Layout(
    content = {
        Box(Modifier.layoutId(Part.MAIN)) { main() }
        if (tags != null) Box(Modifier.layoutId(Part.TAGS)) { tags() }
        if (why != null) Box(Modifier.layoutId(Part.WHY)) { why() }
        Box(Modifier.layoutId(Part.FOOTER)) { footer() }
    },
    modifier = modifier,
) { measurables, constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val part = { id: Part -> measurables.find { it.layoutId == id } }
    val top = Space.s2.roundToPx()
    val gap = Space.s1.roundToPx()
    // How far the button reaches out of the text's column, and past its own row above and below.
    val out = Space.s3.roundToPx()
    val over = Space.s2.roundToPx()
    val body = part(Part.MAIN)!!.measure(loose)
    val button = part(Part.WHY)?.measure(Constraints())
    val buttonRoom = if (button == null) 0 else button.width - out + gap
    val row = part(Part.TAGS)?.measure(loose.copy(maxWidth = (loose.maxWidth - buttonRoom).coerceAtLeast(0)))
    val foot = part(Part.FOOTER)!!.measure(loose)
    val width =
        maxOf(body.width, foot.width, (row?.width ?: 0) + buttonRoom, constraints.minWidth)
            .coerceAtMost(constraints.maxWidth)
    val rowHeight = maxOf(row?.height ?: 0, button?.let { it.height - over * 2 } ?: 0)
    val rowTop = if (rowHeight == 0) body.height else body.height + top
    layout(width, rowTop + rowHeight + foot.height) {
        body.placeRelative(0, 0)
        row?.placeRelative(0, rowTop + (rowHeight - row.height) / 2)
        button?.placeRelative(width + out - button.width, rowTop + (rowHeight - button.height) / 2)
        foot.placeRelative(width - foot.width, rowTop + rowHeight)
    }
}
