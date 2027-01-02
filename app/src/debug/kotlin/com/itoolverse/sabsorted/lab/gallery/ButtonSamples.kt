package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.FilledButton
import com.itoolverse.sabsorted.ui.components.IconOnlyButton
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.theme.Space

@Composable
internal fun ButtonSamples() =
    Panel {
        Captioned(R.string.lab_gallery_control_buttons_kinds) {
            Wrapped {
                FilledButton(stringResource(R.string.lab_gallery_control_continue), onClick = {})
                FilledButton(
                    stringResource(R.string.lab_gallery_control_try_again),
                    onClick = {},
                    icon = R.drawable.ic_refresh_cw,
                )
                FilledButton(stringResource(R.string.lab_gallery_control_turn_on), onClick = {}, enabled = false)
                TextOnlyButton(stringResource(R.string.lab_gallery_control_not_now), onClick = {})
            }
        }
        Captioned(R.string.lab_gallery_control_buttons_icons) {
            Wrapped {
                IconOnlyButton(R.drawable.ic_arrow_left, stringResource(R.string.lab_gallery_control_back), {})
                IconOnlyButton(R.drawable.ic_ellipsis, stringResource(R.string.lab_gallery_control_more_options), {})
                IconOnlyButton(
                    R.drawable.ic_info,
                    stringResource(R.string.lab_gallery_control_why_here),
                    {},
                    quiet = true,
                )
            }
        }
        Captioned(R.string.lab_gallery_control_buttons_wide) {
            Column(
                modifier = Modifier.padding(start = Space.s5, end = Space.s5, top = Space.s3, bottom = Space.s6),
                verticalArrangement = Arrangement.spacedBy(Space.s2),
            ) {
                FilledButton(stringResource(R.string.lab_gallery_control_set_sms_app), onClick = {}, wide = true)
                TextOnlyButton(stringResource(R.string.lab_gallery_control_not_now), onClick = {}, wide = true)
            }
        }
    }
