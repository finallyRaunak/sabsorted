// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.lab.LabRecord
import com.itoolverse.sabsorted.lab.labTime

/** Not a data class: its text would hold the passphrase. */
class LabRestoreState(
    val passphrase: String = "",
    /** The latest backup records of the event log, newest last. */
    val records: List<LabRecord> = emptyList(),
    val busy: Boolean = false,
)

class LabRestoreActions(
    val onPassphrase: (String) -> Unit = {},
    val pickFile: () -> Unit = {},
    val pickFolder: () -> Unit = {},
    val find: () -> Unit = {},
)

@Composable
fun LabRestoreScreen(
    state: LabRestoreState,
    modifier: Modifier = Modifier,
    actions: LabRestoreActions = LabRestoreActions(),
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.lab_backup_title),
                modifier = Modifier.testTag("lab_restore_title_text"),
                style = MaterialTheme.typography.headlineMedium,
            )
            OutlinedTextField(
                value = state.passphrase,
                onValueChange = actions.onPassphrase,
                modifier = Modifier.fillMaxWidth().testTag("lab_restore_passphrase_field"),
                label = { Text(stringResource(R.string.lab_backup_passphrase)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
            Buttons(state, actions)
            Results(state)
        }
    }
}

@Composable
private fun Buttons(
    state: LabRestoreState,
    actions: LabRestoreActions,
) {
    val ready = !state.busy && state.passphrase.isNotEmpty()
    Button(
        onClick = actions.pickFile,
        modifier = Modifier.fillMaxWidth().testTag("lab_restore_file_button"),
        enabled = ready,
    ) {
        Text(stringResource(R.string.lab_backup_pick_file))
    }
    Button(
        onClick = actions.pickFolder,
        modifier = Modifier.fillMaxWidth().testTag("lab_restore_folder_button"),
        enabled = ready,
    ) {
        Text(stringResource(R.string.lab_backup_pick_folder))
    }
    OutlinedButton(
        onClick = actions.find,
        modifier = Modifier.fillMaxWidth().testTag("lab_restore_find_button"),
        enabled = ready,
    ) {
        Text(stringResource(R.string.lab_backup_find))
    }
}

@Composable
private fun Results(state: LabRestoreState) {
    val empty = if (state.busy) R.string.lab_backup_working else R.string.lab_backup_no_result
    if (state.busy || state.records.isEmpty()) {
        Text(text = stringResource(empty), modifier = Modifier.testTag("lab_restore_status_text"))
    }
    state.records.forEachIndexed { index, record ->
        Text(
            text =
                stringResource(
                    R.string.lab_backup_row,
                    labTime(record.wallMillis),
                    record.step.name,
                    record.id,
                    record.value,
                ),
            modifier = Modifier.testTag("lab_restore_result${index}_text"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
