package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
        Row(
            // The button says it all in one go.
            modifier = Modifier.clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(Space.s3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.component_code_label),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = if (copied) copiedWord else groupCode(code),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
            )
            Icon(
                painter = painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_copy),
                contentDescription = null,
                modifier = Modifier.size(Size.iconMedium),
            )
        }
    }
}
