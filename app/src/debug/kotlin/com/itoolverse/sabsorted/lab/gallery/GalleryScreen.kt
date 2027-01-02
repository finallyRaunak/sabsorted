package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.ThemeMode
import com.itoolverse.sabsorted.ui.theme.tones

@Composable
internal fun GalleryScreen(
    mode: ThemeMode,
    onMode: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .background(MaterialTheme.tones.page)
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = stringResource(R.string.lab_gallery_title),
            modifier = Modifier.padding(horizontal = Space.s6, vertical = Space.s3).semantics { heading() },
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.headlineMedium,
        )
        ModeChoice(mode, onMode)
        GallerySection(R.string.lab_gallery_top_bars) { TopBarSamples() }
        GallerySection(R.string.lab_gallery_bar) { BarSamples() }
        GallerySection(R.string.lab_gallery_fab) { FloatingSamples() }
        GallerySection(R.string.lab_gallery_rows) { RowSamples() }
        GallerySection(R.string.lab_gallery_tags) { TagSamples() }
        GallerySection(R.string.lab_gallery_delivery) { DeliverySamples() }
        GallerySection(R.string.lab_gallery_code) { CodeSamples() }
        GallerySection(R.string.lab_gallery_control_buttons) { ButtonSamples() }
        GallerySection(R.string.lab_gallery_control_fields) { FieldSamples() }
        GallerySection(R.string.lab_gallery_control_chips) { ChipSamples() }
        GallerySection(R.string.lab_gallery_control_choices) { ChoiceSamples() }
        GallerySection(R.string.lab_gallery_control_settings_rows) { SettingsSamples() }
        GallerySection(R.string.lab_gallery_control_arrange) { ArrangeSamples() }
        GallerySection(R.string.lab_gallery_sheet_sheets) {
            SheetSamples()
            SheetOpeners()
        }
        GallerySection(R.string.lab_gallery_sheet_dialog) {
            DialogSamples()
            DialogOpener()
        }
        GallerySection(R.string.lab_gallery_sheet_menu) {
            MenuSamples()
            MenuOpener()
        }
        GallerySection(R.string.lab_gallery_sheet_snackbar) {
            UndoSamples()
            UndoOpener()
        }
        GallerySection(R.string.lab_gallery_sheet_banners) { BannerSamples() }
        GallerySection(R.string.lab_gallery_sheet_sender_check) { SenderCodeSamples() }
        GallerySection(R.string.lab_gallery_sheet_progress) { ProgressSamples() }
        GallerySection(R.string.lab_gallery_empty) { EmptySamples() }
        GallerySection(R.string.lab_gallery_small) { SmallSamples() }
        GallerySection(R.string.lab_gallery_hard) { HardSamples() }
    }
}

@Composable
private fun ModeChoice(
    mode: ThemeMode,
    onMode: (ThemeMode) -> Unit,
) {
    val choices =
        listOf(
            Triple(ThemeMode.LIGHT, R.string.lab_gallery_light, "lab_gallery_light_chip"),
            Triple(ThemeMode.DARK, R.string.lab_gallery_dark, "lab_gallery_dark_chip"),
            Triple(ThemeMode.SYSTEM, R.string.lab_gallery_system, "lab_gallery_system_chip"),
        )
    FlowRow(
        modifier = Modifier.padding(horizontal = Space.s6),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        choices.forEach { (choice, words, tag) ->
            FilterChip(
                selected = mode == choice,
                onClick = { onMode(choice) },
                label = { Text(stringResource(words)) },
                modifier = Modifier.testTag(tag),
            )
        }
    }
}

@Composable
private fun GallerySection(
    @StringRes title: Int,
    content: @Composable () -> Unit,
) {
    Text(
        text = stringResource(title),
        modifier = Modifier.padding(horizontal = Space.s6, vertical = Space.s3).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleLarge,
    )
    content()
}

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
