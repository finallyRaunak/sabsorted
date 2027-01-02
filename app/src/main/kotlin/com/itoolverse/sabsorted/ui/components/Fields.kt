@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)

package com.itoolverse.sabsorted.ui.components

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

// The box of a field: Material's own, which draws the focus and error lines and moves between them.
@Composable
private fun FieldBox(
    interactionSource: MutableInteractionSource,
    isError: Boolean,
    shape: Shape,
    fill: Color,
    line: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) = Box(modifier.fillMaxWidth().heightIn(min = Size.fab), Alignment.CenterStart) {
    val colours = MaterialTheme.colorScheme
    OutlinedTextFieldDefaults.Container(
        enabled = true,
        isError = isError,
        interactionSource = interactionSource,
        modifier = Modifier.matchParentSize(),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = fill,
                unfocusedContainerColor = fill,
                errorContainerColor = fill,
                focusedBorderColor = colours.primary,
                unfocusedBorderColor = line,
                errorBorderColor = colours.error,
            ),
        shape = shape,
        focusedBorderThickness = OutlinedTextFieldDefaults.FocusedBorderThickness,
        unfocusedBorderThickness =
            if (isError) {
                OutlinedTextFieldDefaults.FocusedBorderThickness
            } else {
                OutlinedTextFieldDefaults.UnfocusedBorderThickness
            },
    )
    content()
}

// The words and the room for them. The hint stands where the words will.
@Composable
private fun InputArea(
    state: TextFieldState,
    hint: String?,
    inner: @Composable () -> Unit,
    modifier: Modifier,
) = Box(modifier.padding(vertical = Space.s2), Alignment.CenterStart) {
    if (hint != null && state.text.isEmpty()) {
        Text(
            text = hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    inner()
}

@Composable
private fun HelpLine(
    help: String?,
    error: String?,
) {
    val words = error ?: help ?: return
    val colours = MaterialTheme.colorScheme
    // The field speaks its error itself.
    val quiet = if (error != null) Modifier.clearAndSetSemantics {} else Modifier
    Row(
        modifier = quiet.padding(start = Space.s1, end = Space.s1, top = Space.s1),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (error != null) {
            Icon(
                painter = painterResource(R.drawable.ic_circle_alert),
                contentDescription = null,
                modifier = Modifier.size(Size.iconSmall),
                tint = colours.error,
            )
        }
        Text(
            text = words,
            color = if (error != null) colours.error else colours.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (error != null) FontWeight.Medium else null,
        )
    }
}

// The pill of the recipient and search fields.
@Composable
private fun PillField(
    state: TextFieldState,
    hint: String,
    error: String?,
    keyboardOptions: KeyboardOptions,
    onAction: () -> Unit,
    testTag: String,
    modifier: Modifier,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
) {
    val colours = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    BasicTextField(
        state = state,
        modifier = modifier.testTag(testTag).semantics { if (error != null) error(error) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colours.onSurface),
        cursorBrush = SolidColor(colours.primary),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = thenDefault(onAction),
        inputTransformation = replacingLineBreaks(" "),
        interactionSource = interaction,
        decorator =
            TextFieldDecorator { inner ->
                Column {
                    FieldBox(
                        interactionSource = interaction,
                        isError = error != null,
                        shape = CircleShape,
                        fill = colours.surfaceContainerHigh,
                        line = Color.Transparent,
                    ) {
                        Row(
                            modifier = Modifier.padding(start = Space.s4, end = Space.s1),
                            horizontalArrangement = Arrangement.spacedBy(Space.s3),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            start()
                            InputArea(state, hint, inner, Modifier.weight(1f))
                            end()
                        }
                    }
                    HelpLine(help = null, error = error)
                }
            },
    )
}

/**
 * Who a message is for. While it is empty the button at its end swaps between letter and number keys;
 * once something is typed it clears the field.
 */
@Composable
fun RecipientField(
    state: TextFieldState,
    numberKeys: Boolean,
    onNumberKeysChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    error: String? = null,
    testTag: String = "component_recipient_field",
    imeAction: ImeAction = ImeAction.Done,
    onDone: () -> Unit = {},
) = PillField(
    state = state,
    hint = stringResource(R.string.component_recipient_hint),
    error = error,
    keyboardOptions =
        KeyboardOptions(
            keyboardType = if (numberKeys) KeyboardType.Phone else KeyboardType.Text,
            capitalization = KeyboardCapitalization.Words,
            imeAction = imeAction,
        ),
    onAction = onDone,
    testTag = testTag,
    modifier = modifier,
    start = {
        Text(
            text = stringResource(R.string.component_to),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
        )
    },
    end = {
        if (state.text.isEmpty()) {
            val label =
                stringResource(if (numberKeys) R.string.component_letter_keys else R.string.component_number_keys)
            val keys =
                stringResource(
                    if (numberKeys) R.string.component_letter_keys_short else R.string.component_number_keys_short,
                )
            // Not an IconButton: that is one size, and the word grows with the phone's text size.
            Box(
                modifier =
                    Modifier
                        .widthIn(min = Size.touch)
                        .heightIn(min = Size.touch)
                        .clip(CircleShape)
                        .testTag("component_recipient_field_keys")
                        .clickable(role = Role.Button) { onNumberKeysChange(!numberKeys) }
                        .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = keys,
                    modifier = Modifier.padding(horizontal = Space.s1).semantics { hideFromAccessibility() },
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            IconOnlyButton(
                R.drawable.ic_x,
                stringResource(R.string.component_clear),
                state::clearText,
                testTag = "component_recipient_field_clear",
            )
        }
    },
)

/** The search box. */
@Composable
fun SearchField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    hint: String = stringResource(R.string.component_search_hint),
    onSearch: () -> Unit = {},
    testTag: String = "component_search_field",
) = PillField(
    state = state,
    hint = hint,
    error = null,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
    onAction = onSearch,
    testTag = testTag,
    modifier = modifier,
    start = {
        // Named for a screen reader also when the words have taken the hint's place.
        Icon(
            painter = painterResource(R.drawable.ic_search),
            contentDescription = stringResource(R.string.component_search),
            modifier = Modifier.size(Size.iconMedium),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    },
    end = {
        if (state.text.isNotEmpty()) {
            IconOnlyButton(
                R.drawable.ic_x,
                stringResource(R.string.component_clear),
                state::clearText,
                testTag = "component_search_field_clear",
            )
        }
    },
)

/** A person already chosen as the recipient. */
@Composable
fun PersonChip(
    name: String,
    number: String,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_person_chip",
) {
    val colours = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .testTag(testTag)
                .semantics(mergeDescendants = true) {}
                // Round at one line, and words stay inside on several.
                .background(colours.primaryContainer, MaterialTheme.shapes.extraLarge)
                .padding(start = Space.s3),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false).padding(vertical = Space.s0)) {
            Text(
                text = name,
                color = colours.onPrimaryContainer,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = number,
                color = colours.onPrimaryContainer,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
        }
        IconOnlyButton(
            icon = R.drawable.ic_x,
            label = stringResource(R.string.component_remove_person),
            onClick = onRemove,
            testTag = "component_person_chip_remove",
            tint = colours.onPrimaryContainer,
        )
    }
}

// Compose gives a screen reader a hidden field's own characters, marked as a password. The design's
// rule is that they are not there at all, so the dots on screen stand in for them.
private fun Modifier.hiddenFromReaders(
    state: TextFieldState,
    shown: Boolean,
) = if (shown) this else semantics { editableText = AnnotatedString("\u2022".repeat(state.text.length)) }

// No word suggestions and no learning: what is typed here must not come back anywhere else.
@Composable
private fun NoKeyboardMemory(content: @Composable () -> Unit) =
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            next.startInputMethod(
                PlatformTextInputMethodRequest { attributes ->
                    request.createInputConnection(attributes).also {
                        attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                },
            )
        },
        content = content,
    )

/**
 * A passphrase, hidden until [shown]. Hidden, not even its last letter is shown or spoken. The caller
 * keeps [state] out of saved instance state: `remember { TextFieldState() }`, not
 * `rememberTextFieldState()`. A [TextFieldState] prints its text in toString(): never keep [state] in a
 * data class.
 */
@Composable
fun PassphraseField(
    state: TextFieldState,
    shown: Boolean,
    onShownChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String = stringResource(R.string.component_passphrase),
    help: String? = null,
    error: String? = null,
    onDone: () -> Unit = {},
    testTag: String = "component_passphrase_field",
    imeAction: ImeAction = ImeAction.Done,
) {
    val colours = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    NoKeyboardMemory {
        BasicSecureTextField(
            state = state,
            modifier =
                modifier
                    .testTag(testTag)
                    .semantics { if (error != null) error(error) }
                    .hiddenFromReaders(state, shown),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colours.onSurface),
            cursorBrush = SolidColor(colours.primary),
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = imeAction,
                ),
            onKeyboardAction = thenDefault(onDone),
            inputTransformation = replacingLineBreaks(""),
            interactionSource = interaction,
            textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            decorator =
                TextFieldDecorator { inner ->
                    // The label and the help are part of the field's own node, so they are read with it.
                    Column {
                        Text(
                            text = label,
                            modifier =
                                Modifier.padding(start = Space.s1, end = Space.s1, top = Space.s4, bottom = Space.s1),
                            color = colours.onSurface,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FieldBox(
                            interactionSource = interaction,
                            isError = error != null,
                            shape = MaterialTheme.shapes.medium,
                            fill = MaterialTheme.tones.field,
                            line = colours.outline,
                        ) {
                            Row(
                                modifier = Modifier.padding(start = Space.s4, end = Space.s1),
                                horizontalArrangement = Arrangement.spacedBy(Space.s3),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                InputArea(state, null, inner, Modifier.weight(1f))
                                IconOnlyButton(
                                    icon = if (shown) R.drawable.ic_eye_off else R.drawable.ic_eye,
                                    label =
                                        stringResource(
                                            if (shown) {
                                                R.string.component_hide_passphrase
                                            } else {
                                                R.string.component_show_passphrase
                                            },
                                        ),
                                    onClick = { onShownChange(!shown) },
                                    testTag = "component_passphrase_field_eye",
                                )
                            }
                        }
                        HelpLine(help, error)
                    }
                },
        )
    }
}
