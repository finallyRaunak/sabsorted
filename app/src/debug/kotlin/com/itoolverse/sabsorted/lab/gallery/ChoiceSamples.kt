package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CheckRow
import com.itoolverse.sabsorted.ui.components.ColourSwatches
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.RadioRow
import com.itoolverse.sabsorted.ui.components.SwitchRow
import com.itoolverse.sabsorted.ui.theme.ThemeColour

@Composable
private fun Toggle(
    title: Int,
    icon: Int,
    startOn: Boolean,
    note: Int? = null,
    enabled: Boolean = true,
) {
    var on by remember { mutableStateOf(startOn) }
    SwitchRow(
        title = stringResource(title),
        checked = on,
        onCheckedChange = { on = it },
        icon = icon,
        note = note?.let { stringResource(it) },
        enabled = enabled,
    )
}

@Composable
private fun Tick(startTicked: Boolean) {
    var ticked by remember { mutableStateOf(startTicked) }
    CheckRow(stringResource(R.string.lab_gallery_control_move_future), ticked, { ticked = it })
}

@Composable
internal fun ChoiceSamples() =
    Panel {
        Captioned(R.string.lab_gallery_control_switches) {
            GroupCard {
                Toggle(R.string.lab_gallery_control_copy_in_alerts, R.drawable.ic_copy, startOn = true)
                Toggle(R.string.lab_gallery_control_hide_codes, R.drawable.ic_eye_off, startOn = false)
                Toggle(
                    R.string.lab_gallery_control_lock_otps,
                    R.drawable.ic_lock,
                    startOn = false,
                    note = R.string.lab_gallery_control_lock_first,
                    enabled = false,
                )
            }
        }
        Captioned(R.string.lab_gallery_control_checks) {
            // Each row brings the page's side room inside its touch target.
            // Together, with no gap between them, as the design's sheet has them.
            Column {
                Tick(startTicked = false)
                Tick(startTicked = true)
            }
        }
        Captioned(R.string.lab_gallery_control_radios) {
            var picked by remember { mutableIntStateOf(0) }
            GroupCard(Modifier.selectableGroup()) {
                repeat(2) { row ->
                    RadioRow(
                        title = stringResource(R.string.lab_gallery_control_mode_light),
                        selected = picked == row,
                        onSelect = { picked = row },
                        icon = R.drawable.ic_sun,
                    )
                }
            }
        }
        Captioned(R.string.lab_gallery_control_colours) {
            var colour by remember { mutableStateOf(ThemeColour.BLUE) }
            GroupCard { ColourSwatches(colour, { colour = it }) }
        }
    }
