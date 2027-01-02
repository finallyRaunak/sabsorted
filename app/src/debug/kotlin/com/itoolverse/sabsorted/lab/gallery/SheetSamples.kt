package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ActionSheet
import com.itoolverse.sabsorted.ui.components.SheetPanel
import com.itoolverse.sabsorted.ui.components.SheetTile
import com.itoolverse.sabsorted.ui.components.SheetTiles
import com.itoolverse.sabsorted.ui.components.SimChoice
import com.itoolverse.sabsorted.ui.components.SimOption
import com.itoolverse.sabsorted.ui.components.TextOnlyButton

@Composable
internal fun moreTiles(): List<SheetTile> =
    listOf(
        tile(R.drawable.ic_tag, R.string.lab_gallery_sheet_offers, "offers"),
        tile(R.drawable.ic_key_round, R.string.lab_gallery_sheet_otps, "otps"),
        tile(R.drawable.ic_star, R.string.lab_gallery_sheet_starred, "starred"),
        tile(R.drawable.ic_archive, R.string.lab_gallery_sheet_archive_place, "archive"),
        tile(R.drawable.ic_shield_alert, R.string.lab_gallery_sheet_spam, "spam"),
        tile(R.drawable.ic_ban, R.string.lab_gallery_sheet_blocked, "blocked"),
        tile(R.drawable.ic_trash_2, R.string.lab_gallery_sheet_bin, "bin"),
        tile(R.drawable.ic_settings, R.string.lab_gallery_sheet_settings, "settings"),
    )

@Composable
private fun tile(
    icon: Int,
    label: Int,
    tag: String,
) = SheetTile(icon, stringResource(label), "lab_gallery_more_$tag")

// Made-up networks.
internal val madeUpSims =
    listOf(
        SimOption(1, "Tara Mobile", "lab_gallery_sim_1"),
        SimOption(2, "Gagan Telecom", "lab_gallery_sim_2"),
    )

@Composable
internal fun SheetSamples() =
    Panel {
        Captioned(R.string.lab_gallery_sheet_more) {
            var current by rememberSaveable { mutableIntStateOf(0) }
            SheetPanel { SheetTiles(moreTiles(), current, { current = it }) }
        }
        Captioned(R.string.lab_gallery_sheet_sim) {
            var chosen by rememberSaveable { mutableIntStateOf(1) }
            SheetPanel { SimChoice(madeUpSims, chosen, { chosen = it }) }
        }
    }

private enum class Opened { NONE, MORE, SIM }

/** The real sheets, which the pictures cannot show. */
@Composable
internal fun SheetOpeners() {
    var opened by rememberSaveable { mutableStateOf(Opened.NONE) }
    var current by rememberSaveable { mutableIntStateOf(0) }
    var chosen by rememberSaveable { mutableIntStateOf(1) }
    Wrapped {
        TextOnlyButton(
            stringResource(R.string.lab_gallery_sheet_open_more),
            { opened = Opened.MORE },
            testTag = "lab_gallery_open_more",
        )
        TextOnlyButton(
            stringResource(R.string.lab_gallery_sheet_open_sim),
            { opened = Opened.SIM },
            testTag = "lab_gallery_open_sim",
        )
    }
    if (opened == Opened.NONE) return
    ActionSheet(onDismiss = { opened = Opened.NONE }) { close ->
        if (opened == Opened.MORE) {
            SheetTiles(moreTiles(), current, {
                current = it
                close()
            })
        } else {
            SimChoice(madeUpSims, chosen, {
                chosen = it
                close()
            })
        }
    }
}
