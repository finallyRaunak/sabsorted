package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

// A wide button at the bottom of a page is taller and its words larger.
private fun Modifier.asWide(wide: Boolean) =
    if (wide) fillMaxWidth().heightIn(min = Size.fab) else heightIn(min = Size.touch)

@Composable
private fun buttonWords(wide: Boolean): TextStyle =
    if (wide) {
        MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    } else {
        MaterialTheme.typography.labelLarge
    }

/** The one filled button of a page. [wide] is for the bottom of a page. */
@Composable
fun FilledButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    wide: Boolean = false,
    testTag: String = "component_button",
) {
    val colours = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier.asWide(wide).testTag(testTag),
        enabled = enabled,
        colors =
            ButtonDefaults.buttonColors(
                disabledContainerColor = colours.surfaceContainerHighest,
                disabledContentColor = colours.outline,
            ),
        contentPadding = PaddingValues(horizontal = Space.s6, vertical = Space.s2),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, Modifier.size(Size.icon))
            Spacer(Modifier.width(Space.s2))
        }
        Text(text, style = buttonWords(wide), textAlign = TextAlign.Center)
    }
}

/** A button of words alone. */
@Composable
fun TextOnlyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    wide: Boolean = false,
    testTag: String = "component_text_button",
) = TextButton(
    onClick = onClick,
    modifier = modifier.asWide(wide).testTag(testTag),
    enabled = enabled,
    colors = ButtonDefaults.textButtonColors(disabledContentColor = MaterialTheme.colorScheme.outline),
    contentPadding = PaddingValues(horizontal = Space.s3, vertical = Space.s2),
) {
    Text(text, style = buttonWords(wide), textAlign = TextAlign.Center)
}

/** A button that is only an icon, with [label] for a screen reader. [quiet] is for one of lesser weight. */
@Composable
fun IconOnlyButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    quiet: Boolean = false,
    enabled: Boolean = true,
    testTag: String = "component_icon_button",
    tint: Color = Color.Unspecified,
) {
    val colours = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        modifier = modifier.size(Size.touch).testTag(testTag),
        enabled = enabled,
        colors =
            IconButtonDefaults.iconButtonColors(
                contentColor = tint.takeOrElse { if (quiet) colours.onSurfaceVariant else colours.onSurface },
                disabledContentColor = colours.outline,
            ),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = label,
            // The design draws a quiet one's icon smaller.
            modifier = Modifier.size(if (quiet) Size.iconMedium else Size.icon),
        )
    }
}
