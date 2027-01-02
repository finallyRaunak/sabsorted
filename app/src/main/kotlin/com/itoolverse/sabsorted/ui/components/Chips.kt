package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

// The design draws a line of one pixel, as Material does.
private val chipLine
    @Composable get() =
        BorderStroke(
            FilterChipDefaults.filterChipBorder(true, false).width,
            MaterialTheme.colorScheme.outlineVariant,
        )

@Composable
private fun ChipWords(text: String) =
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
    )

/** A filter that is on or off. A chosen one has a check as well as colour. */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_choice_chip",
    role: Role? = null,
) {
    val colours = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { ChipWords(text) },
        modifier =
            modifier
                .heightIn(min = Size.touch)
                .widthIn(min = Size.touch)
                .testTag(testTag)
                // Material says checkbox. A caller with one choice among several says otherwise.
                .semantics { if (role != null) this.role = role },
        leadingIcon =
            if (selected) {
                {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = null,
                        Modifier.size(Size.iconMedium),
                    )
                }
            } else {
                null
            },
        shape = MaterialTheme.shapes.medium,
        colors =
            FilterChipDefaults.filterChipColors(
                labelColor = colours.onSurface,
                selectedContainerColor = colours.primary,
                selectedLabelColor = colours.onPrimary,
                selectedLeadingIconColor = colours.onPrimary,
            ),
        border = if (selected) null else chipLine,
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        // The chip leaves its own gap around a missing icon, so that both ends come to 16 dp.
        contentPadding = PaddingValues(start = if (selected) Space.s4 else Space.s2, end = Space.s2),
    )
}

/** An answer ready to send, offered above the message box. */
@Composable
fun QuickReplyChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_quick_reply_chip",
) = SuggestionChip(
    onClick = onClick,
    label = { ChipWords(text) },
    modifier = modifier.heightIn(min = Size.touch).widthIn(min = Size.touch).testTag(testTag),
    shape = MaterialTheme.shapes.medium,
    colors = SuggestionChipDefaults.suggestionChipColors(labelColor = MaterialTheme.colorScheme.onSurface),
    border = chipLine,
    contentPadding = PaddingValues(horizontal = Space.s2),
)
