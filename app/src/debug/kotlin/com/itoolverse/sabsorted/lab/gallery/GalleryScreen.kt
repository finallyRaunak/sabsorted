package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.QuickReplyChip
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones
import kotlinx.coroutines.launch

/** The choices, a row of section names that stays put, and every section in one lazy list. */
@Composable
internal fun GalleryScreen(
    modifier: Modifier = Modifier,
    sections: List<GallerySection> = gallerySections,
) {
    var choices by rememberSaveable { mutableStateOf(GalleryChoices()) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    SabSortedTheme(choices.mode.theme, choices.colour, black = choices.mode == GalleryMode.BLACK) {
        Column(modifier.fillMaxSize().background(MaterialTheme.tones.page).safeDrawingPadding()) {
            // Item 0 is the choices, so a section's place in the list is one more than in the registry.
            JumpRow(sections) { item -> scope.launch { list.scrollToItem(item) } }
            LazyColumn(Modifier.weight(1f).testTag("lab_gallery_list"), state = list) {
                item(key = "controls") {
                    Column {
                        Title(R.string.lab_gallery_title, MaterialTheme.typography.headlineMedium)
                        GalleryControls(choices, onChoose = { choices = it })
                    }
                }
                items(sections, key = { it.key }) { section ->
                    InChosenWords(choices.language, choices.textScale) {
                        Column(Modifier.fillMaxWidth()) {
                            Title(
                                section.title,
                                MaterialTheme.typography.titleLarge,
                                Modifier.testTag("lab_gallery_heading_${section.key}"),
                            )
                            section.content()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JumpRow(
    sections: List<GallerySection>,
    onJump: (Int) -> Unit,
) = LazyRow(
    contentPadding = PaddingValues(horizontal = Space.s6),
    horizontalArrangement = Arrangement.spacedBy(Space.s2),
) {
    item(key = "top") {
        QuickReplyChip(stringResource(R.string.lab_gallery_jump_top), { onJump(0) }, testTag = "lab_gallery_jump_top")
    }
    itemsIndexed(sections, key = { _, section -> section.key }) { index, section ->
        QuickReplyChip(
            stringResource(section.title),
            { onJump(index + 1) },
            testTag = "lab_gallery_jump_${section.key}",
        )
    }
}

@Composable
private fun Title(
    @StringRes title: Int,
    style: TextStyle,
    modifier: Modifier = Modifier,
) = Text(
    text = stringResource(title),
    modifier = modifier.padding(horizontal = Space.s6, vertical = Space.s3).semantics { heading() },
    color = MaterialTheme.colorScheme.onSurface,
    style = style,
)

// What follows lays the samples out as the design's component sheet does, so that the two compare.

@Composable
internal fun Panel(content: @Composable () -> Unit) =
    Column(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.tones.page).padding(vertical = Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        content()
    }

@Composable
internal fun Captioned(
    @StringRes caption: Int,
    content: @Composable () -> Unit,
) = Column(verticalArrangement = Arrangement.spacedBy(Space.s3 / 2)) {
    Text(
        text = stringResource(caption),
        modifier = Modifier.padding(horizontal = Space.s6),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
    )
    content()
}

@Composable
internal fun Wrapped(content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(
        modifier = Modifier.padding(horizontal = Space.s6),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
        itemVerticalAlignment = Alignment.CenterVertically,
        content = content,
    )
