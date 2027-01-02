package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.parser.MessageType
import com.itoolverse.sabsorted.ui.components.Banner
import com.itoolverse.sabsorted.ui.components.BannerKind
import com.itoolverse.sabsorted.ui.components.FilledButton
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.SenderCode
import com.itoolverse.sabsorted.ui.components.SortingCard
import com.itoolverse.sabsorted.ui.components.SortingCount
import com.itoolverse.sabsorted.ui.components.SortingState
import com.itoolverse.sabsorted.ui.components.TallyRow
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.theme.Space

// Made-up counts.
private const val SORTED = 1240
private const val ALL = 3180
private const val PEOPLE = 700
private const val MONEY = 986

@Composable
internal fun BannerSamples() =
    Panel {
        Captioned(R.string.lab_gallery_sheet_info) {
            Banner(
                BannerKind.INFO,
                R.drawable.ic_clock,
                stringResource(R.string.lab_gallery_sheet_older_title),
                stringResource(R.string.lab_gallery_sheet_older_text),
            )
        }
        Captioned(R.string.lab_gallery_sheet_neutral) {
            Banner(
                BannerKind.PLAIN,
                R.drawable.ic_info,
                stringResource(R.string.lab_gallery_sheet_format_title),
                stringResource(R.string.lab_gallery_sheet_format_text),
            )
        }
        Captioned(R.string.lab_gallery_sheet_warning) {
            Banner(
                BannerKind.WARNING,
                R.drawable.ic_card_sim,
                stringResource(R.string.lab_gallery_sheet_no_sim_title),
                stringResource(R.string.lab_gallery_sheet_no_sim_text),
            )
        }
        Captioned(R.string.lab_gallery_sheet_danger) {
            Banner(
                BannerKind.DANGER,
                R.drawable.ic_triangle_alert,
                stringResource(R.string.lab_gallery_sheet_careful_title),
                stringResource(R.string.lab_gallery_sheet_careful_text),
            ) {
                FilledButton(
                    text = stringResource(R.string.lab_gallery_sheet_block_sender),
                    onClick = {},
                    icon = R.drawable.ic_ban,
                    testTag = "lab_gallery_banner_block",
                )
                TextOnlyButton(
                    text = stringResource(R.string.lab_gallery_sheet_see_why),
                    onClick = {},
                    testTag = "lab_gallery_banner_why",
                )
            }
        }
    }

@Composable
internal fun SenderCodeSamples() =
    Panel {
        // With the room under it that the design gives it in a sheet.
        Box(Modifier.padding(start = Space.s6, end = Space.s6, bottom = Space.s2)) {
            SenderCode("VM", "NILABK", MessageType.SERVICE)
        }
    }

@Composable
internal fun ProgressSamples() =
    Panel {
        SortingCard(SORTED, ALL, SortingState.RUNNING)
        SortingCount(ALL, ALL, SortingState.DONE)
        GroupCard {
            TallyRow(R.drawable.ic_users, stringResource(R.string.lab_gallery_sheet_people), PEOPLE)
            TallyRow(R.drawable.ic_indian_rupee, stringResource(R.string.lab_gallery_sheet_money), MONEY)
        }
    }
