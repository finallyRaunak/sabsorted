package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

/**
 * One category of the inbox, in the list where they are ordered and shown or hidden. With no
 * [onShownChange] it is a row that always shows where it is: no handle, no switch, no moves.
 *
 * The handle is only drawn here: the screen drags by [handle]. A screen reader moves the row with
 * [onMoveUp] and [onMoveDown] instead, each null where the row cannot go.
 */
@Composable
fun CategoryRow(
    name: String,
    @DrawableRes icon: Int,
    shown: Boolean,
    onShownChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    handle: Modifier = Modifier,
    testTag: String = "component_category_row",
) {
    val up = stringResource(R.string.component_move_up)
    val down = stringResource(R.string.component_move_down)
    Row(
        modifier = modifier.fillMaxWidth().padding(start = Space.s1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onShownChange == null) {
            // The room of a handle, so that the names stay in line.
            Box(Modifier.width(Size.touch))
        } else {
            Box(
                // Nothing for a screen reader: it has the actions on the row.
                modifier = handle.size(Size.touch).clearAndSetSemantics { this.testTag = "component_category_handle" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_grip_vertical),
                    contentDescription = null,
                    modifier = Modifier.size(Size.iconMedium),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val does =
            if (onShownChange == null) {
                Modifier.semantics(mergeDescendants = true) {}
            } else {
                Modifier
                    .semantics {
                        customActions =
                            listOfNotNull(
                                onMoveUp?.let { move -> CustomAccessibilityAction(up) { move().let { true } } },
                                onMoveDown?.let { move -> CustomAccessibilityAction(down) { move().let { true } } },
                            )
                    }.toggleable(value = shown, role = Role.Switch, onValueChange = onShownChange)
            }
        ListRow(
            title = name,
            modifier = Modifier.weight(1f).testTag(testTag).then(does),
            icon = icon,
            note = null,
            enabled = true,
            startPadding = false,
        ) {
            if (onShownChange != null) RowSwitch(shown, enabled = true)
        }
    }
}
