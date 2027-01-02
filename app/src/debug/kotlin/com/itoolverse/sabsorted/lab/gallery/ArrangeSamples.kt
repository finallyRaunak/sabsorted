package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.CategoryRow
import com.itoolverse.sabsorted.ui.components.GroupCard

@Composable
internal fun ArrangeSamples() =
    Panel {
        GroupCard {
            var people by remember { mutableStateOf(true) }
            var offers by remember { mutableStateOf(false) }
            CategoryRow(
                name = stringResource(R.string.lab_gallery_tab_people),
                icon = R.drawable.ic_users,
                shown = people,
                onShownChange = { people = it },
                onMoveDown = {},
            )
            CategoryRow(
                name = stringResource(R.string.lab_gallery_control_offers),
                icon = R.drawable.ic_tag,
                shown = offers,
                onShownChange = { offers = it },
                onMoveUp = {},
            )
        }
    }
