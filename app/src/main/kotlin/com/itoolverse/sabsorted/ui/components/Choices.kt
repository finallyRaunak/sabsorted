package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

// The design's switch that is off limits is the same switch, half seen.
private const val OFF_LIMITS_ALPHA = 0.5f

/** The switch of a row. It only shows: the row is what is tapped. */
@Composable
internal fun RowSwitch(
    checked: Boolean,
    enabled: Boolean,
) {
    val colours = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = null,
        modifier = if (enabled) Modifier else Modifier.alpha(OFF_LIMITS_ALPHA),
        thumbContent =
            if (checked) {
                { Icon(painterResource(R.drawable.ic_check), contentDescription = null, Modifier.size(Size.iconSmall)) }
            } else {
                null
            },
        colors = SwitchDefaults.colors(checkedIconColor = colours.primary),
    )
}

/** A setting that is on or off. The whole row switches it. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    note: String? = null,
    enabled: Boolean = true,
    testTag: String = "component_switch_row",
) = ListRow(
    title = title,
    modifier =
        modifier
            .testTag(testTag)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
    icon = icon,
    note = note,
    enabled = enabled,
) {
    RowSwitch(checked, enabled)
}

/** One of several. The whole row chooses it; the group around the rows is `selectableGroup`. */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    note: String? = null,
    enabled: Boolean = true,
    testTag: String = "component_radio_row",
) = ListRow(
    title = title,
    modifier =
        modifier
            .testTag(testTag)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect),
    icon = icon,
    note = note,
    enabled = enabled,
) {
    val colours = MaterialTheme.colorScheme
    Box(Modifier.size(Space.s5), Alignment.Center) {
        RadioButton(
            selected = selected,
            onClick = null,
            // With its own padding, so that the ring ends where the design's does.
            modifier = Modifier.requiredSize(Space.s6),
            enabled = enabled,
            colors = RadioButtonDefaults.colors(unselectedColor = colours.outline),
        )
    }
}

/** A tick with its words. The whole row ticks it. [contentPadding] is the room inside the touch target. */
@Composable
fun CheckRow(
    text: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = Space.s6, vertical = Space.s3),
    testTag: String = "component_check_row",
) = Row(
    modifier =
        modifier
            .fillMaxWidth()
            .testTag(testTag)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange)
            .heightIn(min = Size.touch)
            .padding(contentPadding),
    horizontalArrangement = Arrangement.spacedBy(Space.s3),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colours = MaterialTheme.colorScheme
    Box(Modifier.size(Space.s6), Alignment.Center) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = CheckboxDefaults.colors(uncheckedColor = colours.outline),
        )
    }
    Text(
        text = text,
        color = if (enabled) colours.onSurface else colours.outline,
        style = MaterialTheme.typography.bodyMedium,
    )
}
