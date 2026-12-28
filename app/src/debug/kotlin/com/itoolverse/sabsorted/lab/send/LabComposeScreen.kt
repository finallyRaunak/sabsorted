// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

@file:Suppress("MatchingDeclarationName")

package com.itoolverse.sabsorted.lab.send

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R

/** What the screen shows. */
data class ComposeState(
    val isEmulator: Boolean,
    val number: String,
    val text: String,
    val state: SendState? = null,
    val canUndo: Boolean = false,
    val undoSeconds: Int = 0,
) {
    // The number and the text are content.
    override fun toString() = "ComposeState(state=$state, canUndo=$canUndo)"
}

private fun stateText(state: SendState?) =
    when (state) {
        null -> R.string.lab_send_none
        SendState.DRAFT -> R.string.lab_send_draft
        SendState.UNDO_WAIT -> R.string.lab_send_waiting
        SendState.SENDING -> R.string.lab_send_sending
        SendState.SENT -> R.string.lab_send_sent
        SendState.DELIVERED -> R.string.lab_send_delivered
        SendState.FAILED -> R.string.lab_send_failed
        SendState.UNKNOWN -> R.string.lab_send_unknown
    }

/** Its test tags are also resource ids, so that a script can find the buttons. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LabComposeScreen(
    state: ComposeState,
    modifier: Modifier = Modifier,
    onText: (String) -> Unit = {},
    onSend: () -> Unit = {},
    onUndo: () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(state)
            OutlinedTextField(
                value = state.text,
                onValueChange = onText,
                modifier = Modifier.fillMaxWidth().testTag("lab_compose_box_field"),
                label = { Text(stringResource(R.string.lab_send_box)) },
            )
            Button(
                onClick = onSend,
                modifier = Modifier.fillMaxWidth().testTag("lab_compose_send_button"),
                enabled = state.isEmulator && state.text.isNotBlank() && MADE_UP_NUMBER.matches(state.number),
            ) {
                Text(stringResource(R.string.lab_send_send))
            }
            if (state.canUndo) {
                OutlinedButton(
                    onClick = onUndo,
                    modifier = Modifier.fillMaxWidth().testTag("lab_compose_undo_button"),
                ) {
                    Text(stringResource(R.string.lab_send_undo))
                }
            }
            Text(
                text = stringResource(stateText(state.state)),
                modifier = Modifier.testTag("lab_compose_state_text"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Header(state: ComposeState) {
    Text(
        text = stringResource(R.string.lab_send_title),
        modifier = Modifier.testTag("lab_compose_title_text"),
        style = MaterialTheme.typography.headlineMedium,
    )
    if (!state.isEmulator) {
        Text(
            text = stringResource(R.string.lab_home_not_emulator),
            modifier = Modifier.testTag("lab_compose_emulator_text"),
            color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        text = stringResource(R.string.lab_send_to, state.number),
        modifier = Modifier.testTag("lab_compose_number_text"),
    )
    if (!MADE_UP_NUMBER.matches(state.number)) {
        Text(
            text = stringResource(R.string.lab_send_refused),
            modifier = Modifier.testTag("lab_compose_refused_text"),
            color = MaterialTheme.colorScheme.error,
        )
    }
    Text(
        text = stringResource(R.string.lab_send_undo_time, state.undoSeconds),
        modifier = Modifier.testTag("lab_compose_time_text"),
    )
}
