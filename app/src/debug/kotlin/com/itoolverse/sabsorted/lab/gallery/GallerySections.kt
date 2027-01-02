@file:Suppress("MatchingDeclarationName") // Named for the list of them.

package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import com.itoolverse.sabsorted.R

internal class GallerySection(
    val key: String,
    @StringRes val title: Int,
    val content: @Composable () -> Unit,
)

/** One line for each section, in the order of the design's component sheet. */
internal val gallerySections: List<GallerySection> =
    listOf(
        GallerySection("colours", R.string.lab_gallery_colours) { ColourSamples() },
        GallerySection("top-bars", R.string.lab_gallery_top_bars) { TopBarSamples() },
        GallerySection("nav", R.string.lab_gallery_bar) { BarSamples() },
        GallerySection("fab", R.string.lab_gallery_fab) { FloatingSamples() },
        GallerySection("rows", R.string.lab_gallery_rows) { RowSamples() },
        GallerySection("avatars", R.string.lab_gallery_avatars) { AvatarSamples() },
        GallerySection("tags", R.string.lab_gallery_tags) { TagSamples() },
        GallerySection("delivery", R.string.lab_gallery_delivery) { DeliverySamples() },
        GallerySection("code", R.string.lab_gallery_code) { CodeSamples() },
        GallerySection("bubbles", R.string.lab_gallery_bubbles) { BubbleSamples() },
        GallerySection("composer", R.string.lab_gallery_box) { ComposerSamples() },
        GallerySection("buttons", R.string.lab_gallery_control_buttons) { ButtonSamples() },
        GallerySection("fields", R.string.lab_gallery_control_fields) { FieldSamples() },
        GallerySection("chips", R.string.lab_gallery_control_chips) { ChipSamples() },
        GallerySection("choices", R.string.lab_gallery_control_choices) { ChoiceSamples() },
        GallerySection("settings-rows", R.string.lab_gallery_control_settings_rows) { SettingsSamples() },
        GallerySection("arrange", R.string.lab_gallery_control_arrange) { ArrangeSamples() },
        GallerySection("sheets", R.string.lab_gallery_sheet_sheets) {
            SheetSamples()
            SheetOpeners()
        },
        GallerySection("dialog", R.string.lab_gallery_sheet_dialog) {
            DialogSamples()
            DialogOpener()
        },
        GallerySection("menu", R.string.lab_gallery_sheet_menu) {
            MenuSamples()
            MenuOpener()
        },
        GallerySection("snackbar", R.string.lab_gallery_sheet_snackbar) {
            UndoSamples()
            UndoOpener()
        },
        GallerySection("banners", R.string.lab_gallery_sheet_banners) { BannerSamples() },
        GallerySection("sender-check", R.string.lab_gallery_sheet_sender_check) { SenderCodeSamples() },
        GallerySection("progress", R.string.lab_gallery_sheet_progress) { ProgressSamples() },
        GallerySection("empty", R.string.lab_gallery_empty) { EmptySamples() },
        GallerySection("small", R.string.lab_gallery_small) { SmallSamples() },
        GallerySection("app-icon", R.string.lab_gallery_app_icon) { AppIconSamples() },
        GallerySection("hard", R.string.lab_gallery_hard) { HardSamples() },
    )
