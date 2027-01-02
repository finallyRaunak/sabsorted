@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

/**
 * One choice in a menu. [label] says what it does now, such as "Mute" or "Unmute".
 * Remember the list of them: a new list is drawn again.
 */
class MenuEntry(
    @DrawableRes val icon: Int,
    val label: String,
    val testTag: String,
    val onClick: () -> Unit,
) {
    // By hand, not a data class: the text must not turn up in toString().
    override fun equals(other: Any?) =
        this === other ||
            (
                other is MenuEntry &&
                    icon == other.icon &&
                    label == other.label &&
                    testTag == other.testTag &&
                    onClick == other.onClick
            )

    override fun hashCode() = listOf(icon, label, testTag, onClick).hashCode()
}

/** The menu behind a chat's three dots. Place it in the same box as the button that opens it. */
@Composable
fun ChatMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    entries: List<MenuEntry>,
    modifier: Modifier = Modifier,
    testTag: String = "component_menu",
) {
    // The entries can still be tapped while the menu fades out: one choice for each time it is shown.
    val picked = remember { booleanArrayOf(false) }
    LaunchedEffect(expanded) { if (expanded) picked[0] = false }
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = modifier.testTag(testTag),
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        MenuItems(entries) { entry ->
            if (!picked[0]) {
                picked[0] = true
                onDismiss()
                entry.onClick()
            }
        }
    }
}

/** The same menu without a window, to be drawn in place. */
@Composable
fun ChatMenuPanel(
    entries: List<MenuEntry>,
    modifier: Modifier = Modifier,
) = Surface(
    modifier = modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = MenuDefaults.ShadowElevation,
) {
    Column(Modifier.padding(vertical = Space.s2)) { MenuItems(entries) { it.onClick() } }
}

@Composable
private fun MenuItems(
    entries: List<MenuEntry>,
    onPick: (MenuEntry) -> Unit,
) = entries.forEach { entry ->
    DropdownMenuItem(
        text = {
            Text(
                text = entry.label,
                // With the room that Material leaves, the design's gap after the icon.
                modifier = Modifier.padding(start = Space.s1),
                style = MaterialTheme.typography.bodyLarge,
            )
        },
        onClick = { onPick(entry) },
        modifier = Modifier.testTag(entry.testTag),
        leadingIcon = { Icon(painterResource(entry.icon), contentDescription = null, Modifier.size(Size.icon)) },
        colors =
            MenuDefaults.itemColors(
                textColor = MaterialTheme.colorScheme.onSurface,
                leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        contentPadding = PaddingValues(horizontal = Space.s5),
    )
}
