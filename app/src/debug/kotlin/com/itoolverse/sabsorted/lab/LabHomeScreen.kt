package com.itoolverse.sabsorted.lab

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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the home screen shows. Everything the device decides is in here. */
data class LabHomeState(
    val isEmulator: Boolean,
    val roleHeld: Boolean,
    val permissionsGranted: Int,
    val permissionsTotal: Int,
    /** Null when it cannot be read. */
    val simCount: Int?,
    val lastResult: LabRecord? = null,
    val busy: Boolean = false,
)

class LabHomeActions(
    val requestRole: () -> Unit = {},
    val requestPermissions: () -> Unit = {},
    val addMessages: () -> Unit = {},
    val showLog: () -> Unit = {},
    val clearLog: () -> Unit = {},
    val showGallery: () -> Unit = {},
)

internal fun labTime(wallMillis: Long): String = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date(wallMillis))

@Composable
fun LabHomeScreen(
    state: LabHomeState,
    modifier: Modifier = Modifier,
    actions: LabHomeActions = LabHomeActions(),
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
                text = stringResource(R.string.lab_app_label),
                modifier = Modifier.testTag("lab_home_title_text"),
                style = MaterialTheme.typography.headlineMedium,
            )
            if (!state.isEmulator) {
                Text(
                    text = stringResource(R.string.lab_home_not_emulator),
                    modifier = Modifier.testTag("lab_home_emulator_text"),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Role(state, actions)
            DeviceFacts(state, actions)
            Actions(state, actions)
            LastResult(state.lastResult)
        }
    }
}

@Composable
private fun Role(
    state: LabHomeState,
    actions: LabHomeActions,
) {
    val held = if (state.roleHeld) R.string.lab_home_role_held else R.string.lab_home_role_not_held
    Text(text = stringResource(held), modifier = Modifier.testTag("lab_home_role_text"))
    Button(
        onClick = actions.requestRole,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_role_button"),
        enabled = state.isEmulator && !state.roleHeld,
    ) {
        Text(stringResource(R.string.lab_home_role_button))
    }
}

@Composable
private fun DeviceFacts(
    state: LabHomeState,
    actions: LabHomeActions,
) {
    Text(
        text = stringResource(R.string.lab_home_permissions, state.permissionsGranted, state.permissionsTotal),
        modifier = Modifier.testTag("lab_home_permission_text"),
    )
    Button(
        onClick = actions.requestPermissions,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_permission_button"),
        enabled = state.isEmulator && state.permissionsGranted < state.permissionsTotal,
    ) {
        Text(stringResource(R.string.lab_home_permissions_button))
    }
    Text(
        text =
            state.simCount?.let { stringResource(R.string.lab_home_sims, it) }
                ?: stringResource(R.string.lab_home_sims_unknown),
        modifier = Modifier.testTag("lab_home_sim_text"),
    )
}

@Composable
private fun Actions(
    state: LabHomeState,
    actions: LabHomeActions,
) {
    Button(
        onClick = actions.addMessages,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_seed_button"),
        enabled = state.isEmulator && state.roleHeld && !state.busy,
    ) {
        Text(stringResource(R.string.lab_home_seed))
    }
    OutlinedButton(
        onClick = actions.showLog,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_log_button"),
    ) {
        Text(stringResource(R.string.lab_home_show_log))
    }
    OutlinedButton(
        onClick = actions.clearLog,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_clear_button"),
        enabled = !state.busy,
    ) {
        Text(stringResource(R.string.lab_home_clear_log))
    }
    OutlinedButton(
        onClick = actions.showGallery,
        modifier = Modifier.fillMaxWidth().testTag("lab_home_gallery_button"),
    ) {
        Text(stringResource(R.string.lab_gallery_open))
    }
}

@Composable
private fun LastResult(record: LabRecord?) {
    Text(
        text =
            if (record == null) {
                stringResource(R.string.lab_home_no_result)
            } else {
                stringResource(R.string.lab_home_result, record.step.name, record.value, labTime(record.wallMillis))
            },
        modifier = Modifier.testTag("lab_home_result_text"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
