package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.MessageRow

// Not in the design's sheet: what a real inbox brings.
@Composable
internal fun HardSamples() =
    Panel {
        Captioned(R.string.lab_gallery_hard_long_name) {
            HardRow(R.string.lab_gallery_hard_name, R.string.lab_gallery_text_papa, busy = true)
        }
        Captioned(R.string.lab_gallery_hard_empty) {
            HardRow(R.string.lab_gallery_name_papa, R.string.lab_gallery_hard_nothing)
        }
        Captioned(R.string.lab_gallery_hard_breaks) {
            HardRow(R.string.lab_gallery_name_nila, R.string.lab_gallery_hard_lines)
        }
        ChatHardSamples()
    }

@Composable
private fun HardRow(
    @StringRes name: Int,
    @StringRes snippet: Int,
    busy: Boolean = false,
) = GroupCard {
    val shown = stringResource(name)
    MessageRow(
        avatar = AvatarLook.Business(shown),
        name = shown,
        snippet = stringResource(snippet),
        time = stringResource(R.string.lab_gallery_time_chai),
        onClick = {},
        onLongClick = {},
        unread = busy,
        pinned = busy,
        muted = busy,
    )
}
