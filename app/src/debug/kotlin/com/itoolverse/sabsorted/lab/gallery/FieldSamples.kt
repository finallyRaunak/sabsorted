package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.PassphraseField
import com.itoolverse.sabsorted.ui.components.PersonChip
import com.itoolverse.sabsorted.ui.components.RecipientField
import com.itoolverse.sabsorted.ui.components.SearchField
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

// The bar at the foot of a screen, where the design puts these two fields.
@Composable
private fun Foot(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().background(MaterialTheme.tones.bar)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(Space.s2)) { content() }
    }

@Composable
private fun Recipient(
    words: String,
    error: String? = null,
) {
    val state = remember(words) { TextFieldState(words) }
    var numbers by remember { mutableStateOf(false) }
    Foot { RecipientField(state, numbers, { numbers = it }, error = error) }
}

@Composable
private fun Search(words: String) {
    val state = remember(words) { TextFieldState(words) }
    Foot { SearchField(state) }
}

@Composable
private fun Passphrase(
    words: String,
    startShown: Boolean,
    error: String? = null,
) {
    val state = remember { TextFieldState(words) }
    var shown by remember { mutableStateOf(startShown) }
    PassphraseField(
        state = state,
        shown = shown,
        onShownChange = { shown = it },
        modifier = Modifier.padding(horizontal = Space.s6),
        help = stringResource(R.string.lab_gallery_control_pass_help).takeIf { error == null },
        error = error,
    )
}

@Composable
internal fun FieldSamples() =
    Panel {
        Captioned(R.string.lab_gallery_control_field_empty) { Recipient("") }
        Captioned(R.string.lab_gallery_control_field_error) {
            Recipient(
                stringResource(R.string.lab_gallery_control_short_number),
                error = stringResource(R.string.lab_gallery_control_number_short),
            )
        }
        Captioned(R.string.lab_gallery_control_field_person) {
            Wrapped {
                PersonChip(
                    name = stringResource(R.string.lab_gallery_control_person_name),
                    number = stringResource(R.string.lab_gallery_control_person_number),
                    onRemove = {},
                )
            }
        }
        Captioned(R.string.lab_gallery_control_field_search) { Search("") }
        Captioned(R.string.lab_gallery_control_field_search_text) {
            Search(stringResource(R.string.lab_gallery_control_search_words))
        }
        val secret = stringResource(R.string.lab_gallery_control_secret)
        Captioned(R.string.lab_gallery_control_pass_hidden) { Passphrase(secret, startShown = false) }
        Captioned(R.string.lab_gallery_control_pass_shown) { Passphrase(secret, startShown = true) }
        Captioned(R.string.lab_gallery_control_pass_error) {
            Passphrase(
                secret.dropLast(1),
                startShown = false,
                error = stringResource(R.string.lab_gallery_control_pass_mismatch),
            )
        }
    }
