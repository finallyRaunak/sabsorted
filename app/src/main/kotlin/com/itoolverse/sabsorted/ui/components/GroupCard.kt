package com.itoolverse.sabsorted.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

/** Rows that belong together, on one rounded card. It brings the page's side margins with it. */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier =
        modifier
            .padding(start = Space.s2, end = Space.s2, bottom = Space.s1)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(MaterialTheme.tones.card),
    content = content,
)

/** The words above a group, with an [action] at the end where there is one. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    // With an action, its own height is room enough above and below.
    val around =
        if (action == null) {
            Modifier.padding(start = Space.s6, end = Space.s6, top = Space.s3, bottom = Space.s2)
        } else {
            Modifier.padding(start = Space.s6, end = Space.s2)
        }
    val words = @Composable {
        Text(
            text = text,
            modifier = Modifier.semantics { heading() },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val placed = modifier.fillMaxWidth().then(around)
    if (action == null) {
        Box(placed) { words() }
    } else {
        NameAndEnd(gap = Space.s2, modifier = placed, name = words, end = { Box { action() } })
    }
}
