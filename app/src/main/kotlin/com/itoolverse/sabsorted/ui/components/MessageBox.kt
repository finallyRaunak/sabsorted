@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones
import kotlinx.coroutines.launch

// The field grows to as high as three touch targets, then scrolls.
private const val FIELD_MAX_TOUCHES = 3

/** How much one more text fits, as Android counts it. */
data class SmsCount(
    val left: Int,
    val parts: Int,
)

// With the same idea of white space as a one-line place has.
internal fun hasSomethingToSend(
    text: CharSequence,
    picture: Boolean,
): Boolean = picture || oneLine(text.toString()).isNotEmpty()

/**
 * Where a message is written. [state] holds the draft and is the caller's, so it stays whatever happens here.
 * [sim] is the SIM this chat sends with, or null when that SIM is not in the phone: then it asks to choose, and
 * Send is off. With a [picture], [pictureSize] says how large it is. [quickReplies] are chips above the field.
 * [onSend] must take the draft in the same call, emptying [state] and dropping the picture, and ignore a repeat.
 * Two taps within one frame call it once; a later tap calls it again, so a send the caller refused can be retried.
 * Keeps itself clear of the navigation bar and the keyboard.
 *
 * A [TextFieldState] prints its text in toString(): never keep [state] in a data class.
 */
@Composable
@Suppress("LongParameterList")
fun MessageBox(
    state: TextFieldState,
    sim: Int?,
    onSim: () -> Unit,
    onSend: () -> Unit,
    onAddPicture: () -> Unit,
    modifier: Modifier = Modifier,
    count: SmsCount? = null,
    picture: (@Composable () -> Unit)? = null,
    pictureSize: String = "",
    onRemovePicture: () -> Unit = {},
    quickReplies: (@Composable RowScope.() -> Unit)? = null,
) = BoxBar(modifier) {
    if (quickReplies != null) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = Space.s2, end = Space.s2, top = Space.s1, bottom = Space.s2),
            horizontalArrangement = Arrangement.spacedBy(Space.s2),
            content = quickReplies,
        )
    }
    if (picture != null) Attached(picture, pictureSize, onRemovePicture)
    val somethingToSend by remember(state, picture != null) {
        derivedStateOf { hasSomethingToSend(state.text, picture != null) }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Space.s1),
        verticalAlignment = Alignment.Bottom,
    ) {
        IconOnlyButton(
            R.drawable.ic_image,
            stringResource(R.string.component_add_picture),
            onAddPicture,
            testTag = "component_message_box_add",
        )
        Field(state, sim, onSim, Modifier.weight(1f))
        SendButton(somethingToSend && sim != null) {
            // Read now, not as last drawn: the caller may have taken the draft a moment ago.
            if (hasSomethingToSend(state.text, picture != null)) onSend()
        }
    }
    if (count != null) {
        Text(
            text = pluralStringResource(R.plurals.component_sms_count, count.left, count.left, count.parts),
            modifier = Modifier.fillMaxWidth().padding(start = Space.s4, end = Space.s4, bottom = Space.s1),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
        )
    }
}

/** In place of the message box, where the sender cannot be answered. */
@Composable
fun ClosedMessageBox(modifier: Modifier = Modifier) =
    BoxBar(modifier) {
        Box(Modifier.fillMaxWidth().heightIn(min = Size.touch), Alignment.Center) {
            Text(
                text = stringResource(R.string.component_cannot_reply),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }

@Composable
private fun BoxBar(
    modifier: Modifier,
    content: @Composable () -> Unit,
) = Column(modifier.testTag("component_message_box").fillMaxWidth().background(MaterialTheme.tones.bar)) {
    HorizontalDivider()
    // The higher of the keyboard and the navigation bar, not their sum; nothing where a parent took them already.
    val insets =
        WindowInsets.navigationBars
            .union(WindowInsets.ime)
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    Column(Modifier.windowInsetsPadding(insets).padding(Space.s2)) {
        content()
    }
}

@Composable
private fun SendButton(
    enabled: Boolean,
    onSend: () -> Unit,
) {
    val colours = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    // One send for each frame: a second tap before the screen has answered the first is the same tap.
    var sent by remember { mutableStateOf(false) }
    IconButton(
        onClick = {
            if (!sent) {
                sent = true
                onSend()
                scope.launch {
                    withFrameNanos {}
                    sent = false
                }
            }
        },
        modifier = Modifier.size(Size.touch).testTag("component_message_box_send"),
        enabled = enabled,
        colors =
            IconButtonDefaults.iconButtonColors(
                containerColor = colours.primary,
                contentColor = colours.onPrimary,
                disabledContainerColor = colours.surfaceContainerHighest,
                disabledContentColor = colours.outline,
            ),
    ) {
        Icon(painterResource(R.drawable.ic_send), stringResource(R.string.component_send), Modifier.size(Size.icon))
    }
}

@Composable
private fun Attached(
    picture: @Composable () -> Unit,
    size: String,
    onRemove: () -> Unit,
) = Row(
    modifier = Modifier.padding(start = Space.s2, end = Space.s2, top = Space.s1, bottom = Space.s2),
    horizontalArrangement = Arrangement.spacedBy(Space.s3),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(
        Modifier.size(Size.illustration, Size.fab).clip(MaterialTheme.shapes.medium),
        propagateMinConstraints = true,
    ) {
        picture()
    }
    Column(Modifier.weight(1f)) {
        val title = MaterialTheme.typography.bodyMedium
        Text(
            text = stringResource(R.string.component_picture_message),
            color = MaterialTheme.colorScheme.onSurface,
            style = title,
            fontWeight = FontWeight.SemiBold,
        )
        Text(text = size, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
    }
    IconOnlyButton(
        R.drawable.ic_x,
        stringResource(R.string.component_remove_picture),
        onRemove,
        testTag = "component_message_box_remove",
    )
}

// The rounded box with the field and the SIM in it.
@Composable
private fun Field(
    state: TextFieldState,
    sim: Int?,
    onSim: () -> Unit,
    modifier: Modifier,
) {
    val colours = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.extraLarge
    var focused by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.component_message_hint)
    val style = MaterialTheme.typography.bodyLarge
    FieldAndSim(
        modifier =
            modifier
                .background(colours.surfaceContainerHigh, shape)
                .then(if (focused) Modifier.border(Space.s0, colours.primary, shape) else Modifier),
        field = {
            BasicTextField(
                state = state,
                modifier =
                    Modifier
                        .testTag("component_message_box_field")
                        .onFocusChanged { focused = it.isFocused }
                        .heightIn(min = Size.touch, max = Size.touch * FIELD_MAX_TOUCHES),
                textStyle = style.copy(color = colours.onSurface, textDirection = TextDirection.Content),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                lineLimits = TextFieldLineLimits.MultiLine(),
                cursorBrush = SolidColor(colours.primary),
                decorator = { inner ->
                    Box(
                        modifier =
                            Modifier.padding(
                                start = Space.s4,
                                end = Space.s1,
                                top = Space.s3,
                                bottom = Space.s3,
                            ),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        // Kept, unseen, once something is written: it is the field's name for a screen reader.
                        Text(
                            text = hint,
                            modifier = Modifier.alpha(if (state.text.isEmpty()) 1f else 0f),
                            color = colours.onSurfaceVariant,
                            style = style,
                            maxLines = 1,
                        )
                        inner()
                    }
                },
            )
        },
        sim = { SimButton(sim, onSim) },
    )
}

@Composable
private fun SimButton(
    sim: Int?,
    onSim: () -> Unit,
) {
    val colour = MaterialTheme.colorScheme.onSurface
    val choose = stringResource(R.string.component_choose_sim)
    val change = stringResource(R.string.component_change_sim)
    Row(
        modifier =
            Modifier
                .testTag("component_message_box_sim")
                .clip(MaterialTheme.shapes.extraLarge)
                .clickable(onClickLabel = if (sim == null) choose else change, role = Role.Button, onClick = onSim)
                .then(if (sim == null) Modifier.semantics { contentDescription = choose } else Modifier)
                .heightIn(min = Size.touch)
                .widthIn(min = Size.touch)
                .padding(horizontal = Space.s3),
        horizontalArrangement = Arrangement.spacedBy(Space.s1, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_card_sim), null, Modifier.size(Size.iconMedium), colour)
        Text(
            text =
                if (sim == null) {
                    stringResource(R.string.component_choose)
                } else {
                    stringResource(R.string.component_sim, sim)
                },
            color = colour,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * The SIM beside the field, at its bottom. The field always keeps at least half of the width: where the SIM
 * needs more than the other half, it goes under the field.
 */
@Composable
private fun FieldAndSim(
    field: @Composable () -> Unit,
    sim: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = Layout(
    content = {
        field()
        sim()
    },
    modifier = modifier,
) { (first, second), constraints ->
    val wanted = second.maxIntrinsicWidth(Constraints.Infinity)
    val width =
        if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            // Wide enough that the SIM stays beside the field when this width is then given.
            maxOf(first.maxIntrinsicWidth(Constraints.Infinity), wanted) + wanted
        }
    val button = second.measure(Constraints(maxWidth = width))
    // Asked only for a height, the SIM says that it is as wide as it may be.
    val buttonWidth = minOf(button.width, wanted)
    val beside = buttonWidth <= width / 2
    val fieldWidth = if (beside) width - buttonWidth else width
    val text = first.measure(Constraints(minWidth = fieldWidth, maxWidth = fieldWidth))
    val height = if (beside) maxOf(text.height, button.height) else text.height + button.height
    layout(width, height) {
        text.placeRelative(0, if (beside) height - text.height else 0)
        button.placeRelative(width - button.width, height - button.height)
    }
}
