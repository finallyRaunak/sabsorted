package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

/** What was just done, with the way back. */
@Composable
fun UndoMessage(
    message: String,
    undoLabel: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_undo",
) {
    val colours = MaterialTheme.colorScheme
    BoxWithConstraints(modifier) {
        // With large text the button goes under the words rather than squeeze them.
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val words = measurer.measure(message, MaterialTheme.typography.bodyMedium).size.width
        val label = measurer.measure(undoLabel, MaterialTheme.typography.labelLarge).size.width
        // Material's room around the words, and the button's own.
        val around = with(density) { (Space.s4 + Space.s2 + Space.s2 + Space.s3 + Space.s3 + Space.s1).roundToPx() }
        val below = density.fontScale > 1f && words + label + around > constraints.maxWidth
        val button: @Composable () -> Unit = {
            TextButton(
                onClick = onUndo,
                modifier =
                    Modifier
                        .padding(start = Space.s2, top = Space.s1, end = Space.s1, bottom = Space.s1)
                        .heightIn(min = Size.touch)
                        .testTag("component_undo_button"),
                colors = ButtonDefaults.textButtonColors(contentColor = colours.inversePrimary),
                contentPadding = ButtonDefaults.TextButtonContentPadding,
            ) {
                Text(undoLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
        Snackbar(
            modifier = Modifier.testTag(testTag),
            actionOnNewLine = below,
            // Material gives its own line to an action only. Beside the words, the place for a close button has
            // no room of Material's own after it.
            action = button.takeIf { below },
            dismissAction = button.takeUnless { below },
            shape = MaterialTheme.shapes.medium,
            containerColor = colours.inverseSurface,
            contentColor = colours.inverseOnSurface,
            actionContentColor = colours.inversePrimary,
            dismissActionContentColor = colours.inversePrimary,
        ) {
            // Room for many lines of large text, which Material's own would leave touching the edges.
            Text(message, Modifier.padding(vertical = Space.s2), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Where undo messages appear: put it above the bottom bar. It announces each message once and keeps it for as long
 * as the phone's accessibility setting asks.
 */
@Composable
fun UndoHost(
    state: SnackbarHostState,
    modifier: Modifier = Modifier,
) = SnackbarHost(state, modifier) { data ->
    UndoMessage(
        message = data.visuals.message,
        undoLabel = data.visuals.actionLabel.orEmpty(),
        onUndo = data::performAction,
        modifier = Modifier.padding(horizontal = Space.s3),
    )
}

/**
 * Shows [message] in place of any earlier one. True when the person asks to undo. False when the time is up, and also
 * when a newer message replaced this one: the caller must not delete anything for good on false.
 */
suspend fun SnackbarHostState.showUndo(
    message: String,
    undoLabel: String,
): Boolean {
    currentSnackbarData?.dismiss()
    // With an action Material would otherwise keep it for good.
    return showSnackbar(message, undoLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed
}
