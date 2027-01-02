package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ChoiceChip
import com.itoolverse.sabsorted.ui.components.QuickReplyChip
import com.itoolverse.sabsorted.ui.theme.Space

private val CATEGORIES =
    listOf(R.string.lab_gallery_tab_all, R.string.lab_gallery_tab_people, R.string.lab_gallery_tab_money)

@Composable
private fun Filter(
    words: Int,
    startChosen: Boolean,
) {
    var chosen by remember { mutableStateOf(startChosen) }
    ChoiceChip(stringResource(words), chosen, { chosen = !chosen })
}

@Composable
internal fun ChipSamples() =
    Panel {
        // A row of chips has its own, narrower margins.
        FlowRow(
            modifier =
                Modifier
                    .padding(start = Space.s2, end = Space.s2, top = Space.s1, bottom = Space.s2)
                    .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(Space.s2),
            verticalArrangement = Arrangement.spacedBy(Space.s2),
        ) {
            Filter(R.string.lab_gallery_control_chip_month, startChosen = true)
            var open by remember { mutableIntStateOf(0) }
            CATEGORIES.forEachIndexed { at, words ->
                ChoiceChip(stringResource(words), open == at, { open = at }, role = Role.RadioButton)
            }
        }
        Captioned(R.string.lab_gallery_control_quick_replies) {
            Wrapped {
                QuickReplyChip(stringResource(R.string.lab_gallery_control_reply_okay), onClick = {})
                QuickReplyChip(stringResource(R.string.lab_gallery_control_reply_way), onClick = {})
                QuickReplyChip(stringResource(R.string.lab_gallery_control_reply_call), onClick = {})
            }
        }
    }
