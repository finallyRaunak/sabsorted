package com.itoolverse.sabsorted.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.ui.theme.BODY_LINE
import com.itoolverse.sabsorted.ui.theme.Space

// The design's line height for running text, --line-body, which the big letters keep here.

/** The letter an ending is written with, and what it says the sender registered for. */
private class Ending(
    val letter: String,
    @StringRes val words: Int,
)

private fun endingOf(type: MessageType): Ending? =
    when (type) {
        MessageType.PROMOTIONAL -> Ending("P", R.string.component_sender_promotional)
        MessageType.SERVICE -> Ending("S", R.string.component_sender_service)
        MessageType.TRANSACTIONAL -> Ending("T", R.string.component_sender_transactional)
        MessageType.GOVERNMENT -> Ending("G", R.string.component_sender_government)
        MessageType.NONE -> null
    }

/**
 * The parts of a business sender's name, such as VM-NILABK-S: [operator] "VM", [code] "NILABK" and the ending for
 * [type]. It explains the name only; it says nothing of the message.
 */
@Composable
fun SenderCode(
    operator: String,
    code: String,
    type: MessageType,
    modifier: Modifier = Modifier,
    testTag: String = "component_sender_code",
) {
    val ending = endingOf(type)
    val parts =
        listOfNotNull(
            operator to stringResource(R.string.component_sender_operator),
            code to stringResource(R.string.component_sender_name),
            ending?.let { it.letter to stringResource(it.words) },
        )
    // Side by side, or one under the other where a word would break.
    EvenColumns(listOf(parts.size, 1), Space.s1, modifier.fillMaxWidth().testTag(testTag)) {
        parts.forEach { (letters, words) -> Part(letters, words) }
    }
}

@Composable
private fun Part(
    letters: String,
    words: String,
) = Column(
    modifier =
        Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium)
            .padding(horizontal = Space.s2, vertical = Space.s3)
            .semantics(mergeDescendants = true) {},
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val colours = MaterialTheme.colorScheme
    val big = MaterialTheme.typography.titleLarge
    Text(
        text = letters,
        color = colours.onSurface,
        style = big.copy(lineHeight = big.fontSize * BODY_LINE),
        textAlign = TextAlign.Center,
    )
    Text(
        text = words,
        color = colours.onSurface,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}
