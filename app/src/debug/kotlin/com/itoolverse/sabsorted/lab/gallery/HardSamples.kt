package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.Banner
import com.itoolverse.sabsorted.ui.components.BannerKind
import com.itoolverse.sabsorted.ui.components.FilledButton
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.MessageRow
import com.itoolverse.sabsorted.ui.components.TextOnlyButton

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
        Captioned(R.string.lab_gallery_hard_banners) {
            HardBanner(
                BannerKind.INFO,
                R.drawable.ic_clock,
                R.string.lab_gallery_sheet_older_title,
                R.string.lab_gallery_sheet_older_text,
            )
            HardBanner(
                BannerKind.WARNING,
                R.drawable.ic_card_sim,
                R.string.lab_gallery_sheet_no_sim_title,
                R.string.lab_gallery_sheet_no_sim_text,
            )
        }
    }

// A coloured banner gives its buttons its own colours.
@Composable
private fun HardBanner(
    kind: BannerKind,
    @DrawableRes icon: Int,
    @StringRes title: Int,
    @StringRes text: Int,
) = Banner(kind, icon, stringResource(title), stringResource(text)) {
    FilledButton(
        text = stringResource(R.string.lab_gallery_sheet_block_sender),
        onClick = {},
        testTag = "lab_gallery_hard_banner_block",
    )
    TextOnlyButton(
        text = stringResource(R.string.lab_gallery_sheet_see_why),
        onClick = {},
        testTag = "lab_gallery_hard_banner_why",
    )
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
