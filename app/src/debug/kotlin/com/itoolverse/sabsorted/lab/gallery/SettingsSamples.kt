package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.SectionHeader
import com.itoolverse.sabsorted.ui.components.SettingsRow
import com.itoolverse.sabsorted.ui.components.StatusRow

@Composable
internal fun SettingsSamples() =
    Panel {
        SectionHeader(stringResource(R.string.lab_gallery_control_privacy))
        GroupCard {
            SettingsRow(
                title = stringResource(R.string.lab_gallery_control_app_lock),
                icon = R.drawable.ic_lock,
                note = stringResource(R.string.lab_gallery_control_off),
                onClick = {},
            )
            SettingsRow(
                title = stringResource(R.string.lab_gallery_control_change_pass),
                icon = R.drawable.ic_lock,
                onClick = {},
            )
            SettingsRow(
                title = stringResource(R.string.lab_gallery_control_delete_after),
                icon = R.drawable.ic_clock,
                note = stringResource(R.string.lab_gallery_control_hours),
                onClick = {},
                enabled = false,
            )
        }
        GroupCard {
            StatusRow(
                title = stringResource(R.string.lab_gallery_control_is_sms_app),
                note = stringResource(R.string.lab_gallery_control_arrive_here),
                icon = R.drawable.ic_circle_check,
            )
        }
    }
