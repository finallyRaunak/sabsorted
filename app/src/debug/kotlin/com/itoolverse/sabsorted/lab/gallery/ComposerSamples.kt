package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ClosedMessageBox
import com.itoolverse.sabsorted.ui.components.MessageBox
import com.itoolverse.sabsorted.ui.components.SmsCount
import com.itoolverse.sabsorted.ui.theme.Size
import com.itoolverse.sabsorted.ui.theme.Space

private val REPLIES =
    listOf(R.string.lab_gallery_chip_okay, R.string.lab_gallery_chip_way, R.string.lab_gallery_chip_later)

// As Android would count the two drafts.
private val PLAIN_COUNT = SmsCount(left = 147, parts = 1)
private val HINDI_COUNT = SmsCount(left = 47, parts = 1)

/** The message box in the design's states. Nothing is ever sent from here. */
@Composable
internal fun ComposerSamples() =
    Panel {
        Captioned(R.string.lab_gallery_box_empty) { Sample(sim = 1, replies = true) }
        Captioned(R.string.lab_gallery_box_text) {
            Sample(R.string.lab_gallery_draft_see, sim = 2, count = PLAIN_COUNT)
        }
        Captioned(R.string.lab_gallery_box_hindi) { Sample(R.string.lab_gallery_draft_hindi, count = HINDI_COUNT) }
        Captioned(R.string.lab_gallery_box_picture) { Sample(R.string.lab_gallery_draft_table, picture = true) }
        Captioned(R.string.lab_gallery_box_no_sim) { Sample(R.string.lab_gallery_draft_reach, sim = null) }
        Captioned(R.string.lab_gallery_box_closed) { ClosedMessageBox() }
    }

@Composable
private fun Sample(
    @StringRes draft: Int? = null,
    sim: Int? = 1,
    count: SmsCount? = null,
    picture: Boolean = false,
    replies: Boolean = false,
) {
    val state = rememberTextFieldState(if (draft == null) "" else stringResource(draft))
    MessageBox(
        state = state,
        sim = sim,
        onSim = {},
        onSend = {},
        onAddPicture = {},
        count = count,
        picture = if (picture) ({ SamplePicture(inset = Space.s1) }) else null,
        pictureSize = stringResource(R.string.lab_gallery_picture_size),
        quickReplies =
            if (replies) {
                { REPLIES.forEach { Reply(it) } }
            } else {
                null
            },
    )
}

// A stand-in until the design's own quick reply chip is built.
@Composable
private fun Reply(
    @StringRes words: Int,
) = SuggestionChip(
    onClick = {},
    label = { Text(stringResource(words), style = MaterialTheme.typography.labelLarge) },
    modifier = Modifier.heightIn(min = Size.touch),
)
