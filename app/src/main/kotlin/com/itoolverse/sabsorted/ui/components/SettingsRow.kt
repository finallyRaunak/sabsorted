package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.NameTightLineHeight
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.TightLines
import com.itoolverse.sabsorted.ui.theme.tones

/** The look of a row of settings or choices. [modifier] makes it do something; [end] stands at its end. */
@Composable
internal fun ListRow(
    title: String,
    modifier: Modifier,
    @DrawableRes icon: Int?,
    note: String?,
    enabled: Boolean,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    startPadding: Boolean = true,
    end: @Composable () -> Unit = {},
) = Row(
    modifier =
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.touch + Space.s4)
            .padding(
                start = if (startPadding) Space.s4 else Space.s1,
                end = Space.s4,
                top = Space.s3,
                bottom = Space.s3,
            ),
    horizontalArrangement = Arrangement.spacedBy(Space.s4),
    verticalAlignment = Alignment.CenterVertically,
) {
    val colours = MaterialTheme.colorScheme
    if (icon != null) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(Size.icon),
            tint = if (enabled) iconTint else colours.outline,
        )
    }
    Column(Modifier.weight(1f)) {
        Text(
            text = title,
            color = if (enabled) colours.onSurface else colours.outline,
            // These words wrap and are never cut with an ellipsis, so the line may be tight.
            style =
                MaterialTheme.typography.titleMedium.copy(
                    lineHeight = NameTightLineHeight,
                    lineHeightStyle = TightLines,
                ),
        )
        if (note != null) {
            Text(
                text = note,
                color = if (enabled) colours.onSurfaceVariant else colours.outline,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeightStyle = TightLines),
            )
        }
    }
    end()
}

/** A setting that leads somewhere when [onClick] is given, with a chevron then. */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    note: String? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    testTag: String = "component_settings_row",
) {
    val does =
        if (onClick == null) {
            Modifier.semantics(mergeDescendants = true) { if (!enabled) disabled() }
        } else {
            Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        }
    ListRow(title, modifier.testTag(testTag).then(does), icon, note, enabled) {
        if (onClick != null) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(Size.iconMedium),
                tint =
                    if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
            )
        }
    }
}

/** How something stands, with nothing to tap: its icon is green. */
@Composable
fun StatusRow(
    title: String,
    note: String,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    testTag: String = "component_status_row",
) = ListRow(
    title = title,
    modifier = modifier.testTag(testTag).semantics(mergeDescendants = true) {},
    icon = icon,
    note = note,
    enabled = true,
    iconTint = MaterialTheme.tones.credit.ink,
)
