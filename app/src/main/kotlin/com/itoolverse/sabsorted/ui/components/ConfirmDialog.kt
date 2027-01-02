package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.motion

/**
 * A choice to make before going on. Back and a tap outside cancel. The keyboard starts on Cancel, so that what
 * cannot be undone is never one key press away.
 *
 * [onConfirm] runs at most once for each time the dialog is shown. The caller closes it, also after the action
 * failed: one that stays open has a confirm button that does nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String = "component_dialog",
) {
    // The design's margin, as a width: room left inside the dialog would take the taps meant for outside it.
    val screen = LocalWindowInfo.current.containerSize.width
    val width = with(LocalDensity.current) { screen.toDp() } - Space.s6 - Space.s6
    // Confirmed at most once for each time it is shown, and never after Cancel, however fast the taps. Cancel, Back
    // and a tap outside always work, so that nobody is held in a dialog that stays open.
    val answered = remember { booleanArrayOf(false) }
    val dismiss = {
        answered[0] = true
        onDismiss()
    }
    val confirm = {
        if (!answered[0]) {
            answered[0] = true
            onConfirm()
        }
    }
    BasicAlertDialog(
        onDismissRequest = dismiss,
        modifier = modifier.widthIn(max = width).testTag(testTag),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        DialogWindow()
        val cancel = remember { FocusRequester() }
        LaunchedEffect(cancel) { cancel.requestFocus() }
        DialogBody(
            title = title,
            text = text,
            confirmLabel = confirmLabel,
            onConfirm = confirm,
            onDismiss = dismiss,
            cancelModifier = Modifier.focusRequester(cancel),
            scrolls = true,
        )
    }
}

// The window has its own dimming and movement, which the design's scrim and the motion setting replace.
@Composable
private fun DialogWindow() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val dim = MaterialTheme.colorScheme.scrim.alpha
    val still = MaterialTheme.motion.standardMillis == 0
    SideEffect {
        window.setDimAmount(dim)
        if (still) window.setWindowAnimations(0)
    }
}

/** What a [ConfirmDialog] holds, without a window. */
@Composable
fun ConfirmContent(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) = DialogBody(title, text, confirmLabel, onConfirm, onDismiss, modifier)

@Composable
private fun DialogBody(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    cancelModifier: Modifier = Modifier,
    scrolls: Boolean = false,
) = Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.extraLarge,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val colours = MaterialTheme.colorScheme
    Column(Modifier.padding(start = Space.s4, end = Space.s4, bottom = Space.s4)) {
        // The buttons stay where they are when the words are too many for the screen.
        // Only in the window: a page that scrolls gives no height to share.
        val words =
            if (scrolls) {
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
            } else {
                Modifier
            }
        Column(words.padding(top = Space.s6)) {
            Text(
                text = title,
                modifier =
                    Modifier
                        .padding(start = Space.s2, end = Space.s2, bottom = Space.s3)
                        .semantics { heading() },
                color = colours.onSurface,
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                text = text,
                modifier = Modifier.padding(start = Space.s2, end = Space.s2, top = Space.s2, bottom = Space.s4),
                color = colours.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        FlowRow(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(Space.s1, Alignment.End),
        ) {
            TextOnlyButton(
                text = stringResource(R.string.component_cancel),
                onClick = onDismiss,
                modifier = cancelModifier,
                testTag = "component_dialog_cancel",
            )
            TextOnlyButton(confirmLabel, onConfirm, testTag = "component_dialog_confirm")
        }
    }
}
