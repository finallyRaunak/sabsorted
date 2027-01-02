@file:Suppress("MatchingDeclarationName") // Named for the component, not for what it takes.

package com.itoolverse.sabsorted.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

/** The button of an empty state. */
class EmptyAction(
    @DrawableRes val icon: Int,
    val label: String,
    val testTag: String,
    val onClick: () -> Unit,
) {
    // By hand, not a data class: the text must not turn up in toString().
    override fun equals(other: Any?) =
        this === other ||
            (
                other is EmptyAction &&
                    icon == other.icon &&
                    label == other.label &&
                    testTag == other.testTag &&
                    onClick == other.onClick
            )

    override fun hashCode() = listOf(icon, label, testTag, onClick).hashCode()
}

/** What an empty list says: what will appear there, and a button only where there is something to do. */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    action: EmptyAction? = null,
) = Column(
    modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Space.s8),
    verticalArrangement = Arrangement.spacedBy(Space.s3, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    val colours = MaterialTheme.colorScheme
    Box(
        Modifier.size(Size.illustration).background(colours.primaryContainer, MaterialTheme.shapes.extraLarge),
        Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(Space.s12),
            tint = colours.onPrimaryContainer,
        )
    }
    Text(
        text = title,
        modifier = Modifier.semantics { heading() },
        color = colours.onSurface,
        style = MaterialTheme.typography.titleLarge,
        textAlign = TextAlign.Center,
    )
    Text(
        text = text,
        modifier = Modifier.padding(bottom = Space.s3),
        color = colours.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
    if (action != null) {
        Button(
            onClick = action.onClick,
            modifier = Modifier.heightIn(min = Size.touch).testTag(action.testTag),
            contentPadding = PaddingValues(horizontal = Space.s6, vertical = Space.s2),
        ) {
            Icon(painterResource(action.icon), contentDescription = null, Modifier.size(Size.icon))
            Spacer(Modifier.width(Space.s2))
            Text(action.label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
