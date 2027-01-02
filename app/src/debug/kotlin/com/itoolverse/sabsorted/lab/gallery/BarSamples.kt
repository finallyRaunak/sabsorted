package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.BarItem
import com.itoolverse.sabsorted.ui.components.BottomBar
import com.itoolverse.sabsorted.ui.components.SelectionBar

private class Entry(
    @DrawableRes val icon: Int,
    @StringRes val label: Int,
    val name: String,
)

private val TABS =
    listOf(
        Entry(R.drawable.ic_inbox, R.string.lab_gallery_tab_all, "all"),
        Entry(R.drawable.ic_users, R.string.lab_gallery_tab_people, "people"),
        Entry(R.drawable.ic_indian_rupee, R.string.lab_gallery_tab_money, "money"),
        Entry(R.drawable.ic_package, R.string.lab_gallery_tab_orders, "orders"),
        Entry(R.drawable.ic_layout_grid, R.string.lab_gallery_tab_more, "more"),
    )

private val ACTIONS =
    listOf(
        Entry(R.drawable.ic_mail_open, R.string.lab_gallery_act_read, "read"),
        Entry(R.drawable.ic_archive, R.string.lab_gallery_act_archive, "archive"),
        Entry(R.drawable.ic_pin, R.string.lab_gallery_act_pin, "pin"),
        Entry(R.drawable.ic_trash_2, R.string.lab_gallery_act_delete, "delete"),
        Entry(R.drawable.ic_ellipsis, R.string.lab_gallery_act_more, "more"),
    )

@Composable
private fun items(
    entries: List<Entry>,
    bar: String,
) = entries.map { BarItem(it.icon, stringResource(it.label), "lab_gallery_${bar}_${it.name}") }

@Composable
internal fun BarSamples() =
    Panel {
        Captioned(R.string.lab_gallery_bar_all_open) { TabBar("first", startOpen = 0) }
        Captioned(R.string.lab_gallery_bar_more_open) { TabBar("second", startOpen = TABS.lastIndex) }
        Captioned(R.string.lab_gallery_bar_selecting) { SelectionBar(items(ACTIONS, "selection"), onTap = {}) }
    }

@Composable
private fun TabBar(
    bar: String,
    startOpen: Int,
) {
    var open by remember { mutableIntStateOf(startOpen) }
    BottomBar(items(TABS, bar), open, onOpen = { open = it })
}
