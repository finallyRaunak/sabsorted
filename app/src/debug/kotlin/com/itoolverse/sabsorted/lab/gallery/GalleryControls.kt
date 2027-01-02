package com.itoolverse.sabsorted.lab.gallery

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ChoiceChip
import com.itoolverse.sabsorted.ui.components.ColourSwatches
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.ThemeColour
import com.itoolverse.sabsorted.ui.theme.ThemeMode
import java.io.Serializable
import java.util.Locale

internal enum class GalleryMode(
    val theme: ThemeMode,
    @StringRes val words: Int,
) {
    LIGHT(ThemeMode.LIGHT, R.string.lab_gallery_light),
    DARK(ThemeMode.DARK, R.string.lab_gallery_dark),
    BLACK(ThemeMode.DARK, R.string.lab_gallery_black),
    SYSTEM(ThemeMode.SYSTEM, R.string.lab_gallery_system),
}

/** Kept while the gallery is open, and nowhere else. No text size or language means the phone's own. */
internal data class GalleryChoices(
    val mode: GalleryMode = GalleryMode.SYSTEM,
    val colour: ThemeColour = ThemeColour.BLUE,
    val textScale: Float? = null,
    val language: String? = null,
) : Serializable {
    private companion object {
        const val serialVersionUID = 1L
    }
}

private const val LARGER = 1.3f

private val TEXT_SIZES =
    listOf(
        1f to R.string.lab_gallery_size_100,
        LARGER to R.string.lab_gallery_size_130,
        2f to R.string.lab_gallery_size_200,
    )

private val LANGUAGES =
    listOf(
        null to R.string.lab_gallery_system,
        "en" to R.string.lab_gallery_language_en,
        "hi" to R.string.lab_gallery_language_hi,
    )

@Composable
internal fun GalleryControls(
    choices: GalleryChoices,
    onChoose: (GalleryChoices) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s3)) {
    Captioned(R.string.lab_gallery_mode) {
        OneOf {
            GalleryMode.entries.forEach {
                Choice(it.words, choices.mode == it, it.name.lowercase()) { onChoose(choices.copy(mode = it)) }
            }
        }
    }
    Captioned(R.string.lab_gallery_colour) {
        ColourSwatches(choices.colour, { onChoose(choices.copy(colour = it)) })
    }
    Captioned(R.string.lab_gallery_text_size) {
        val shown = choices.textScale ?: LocalConfiguration.current.fontScale
        OneOf {
            TEXT_SIZES.forEach { (scale, words) ->
                Choice(words, shown == scale, "size_${(scale * PERCENT).toInt()}") {
                    onChoose(choices.copy(textScale = scale))
                }
            }
        }
    }
    Captioned(R.string.lab_gallery_language) {
        OneOf {
            LANGUAGES.forEach { (language, words) ->
                Choice(words, choices.language == language, "language_${language ?: "phone"}") {
                    onChoose(choices.copy(language = language))
                }
            }
        }
    }
}

private const val PERCENT = 100

@Composable
private fun OneOf(content: @Composable () -> Unit) =
    FlowRow(
        modifier = Modifier.selectableGroup().padding(horizontal = Space.s6),
        horizontalArrangement = Arrangement.spacedBy(Space.s2),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        content()
    }

@Composable
private fun Choice(
    @StringRes words: Int,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) = ChoiceChip(
    text = stringResource(words),
    selected = selected,
    onClick = onClick,
    testTag = "lab_gallery_${tag}_chip",
    role = Role.RadioButton,
)

// The activity stays underneath, so that whatever looks for it still finds it.
private class OtherResources(
    base: Context,
    private val other: Context,
) : ContextWrapper(base) {
    override fun getResources(): Resources = other.resources
}

/**
 * [content] in another language and text size, through the composition alone: the phone's settings and the rest of
 * the screen stay as they are. A dialog, sheet or menu that opens its own window goes back to the phone's.
 */
@SuppressLint("AppBundleLocaleChanges") // Debug builds only, which are not split by language.
@Composable
internal fun InChosenWords(
    language: String?,
    textScale: Float?,
    content: @Composable () -> Unit,
) {
    val base = LocalContext.current
    val phone = LocalConfiguration.current
    val density = LocalDensity.current.density
    val configuration =
        remember(phone, language, textScale) {
            Configuration(phone).apply {
                language?.let { setLocale(Locale.forLanguageTag(it)) }
                textScale?.let { fontScale = it }
            }
        }
    val context = remember(base, configuration) { OtherResources(base, base.createConfigurationContext(configuration)) }
    CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides configuration,
        // The same scaling as the phone's own, which grows large text less than small.
        LocalDensity provides Density(density, configuration.fontScale),
        content = content,
    )
}
