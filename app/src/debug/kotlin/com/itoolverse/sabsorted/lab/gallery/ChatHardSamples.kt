package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.MessageBubble
import com.itoolverse.sabsorted.ui.components.SendState
import com.itoolverse.sabsorted.ui.theme.Space

// States and texts that the design does not draw.
@Composable
internal fun ChatHardSamples() {
    Captioned(R.string.lab_gallery_hard_not_delivered) {
        HardBubble(R.string.lab_gallery_chat_seven, SendState.NOT_DELIVERED)
    }
    Captioned(R.string.lab_gallery_hard_send_again) {
        HardBubble(R.string.lab_gallery_chat_floor, SendState.UNKNOWN, onSendAgain = {})
    }
    Captioned(R.string.lab_gallery_hard_long_word) { HardBubble(R.string.lab_gallery_hard_word) }
    Captioned(R.string.lab_gallery_hard_empty) { HardBubble(R.string.lab_gallery_hard_blank) }
    Captioned(R.string.lab_gallery_hard_rtl) { HardBubble(R.string.lab_gallery_hard_urdu) }
}

// With a state it is a sent message, without one a received one.
@Composable
private fun HardBubble(
    @StringRes text: Int,
    state: SendState? = null,
    onSendAgain: (() -> Unit)? = null,
) = MessageBubble(
    text = stringResource(text),
    time = "9:36",
    mine = state != null,
    modifier = Modifier.padding(horizontal = Space.s3),
    sender = stringResource(R.string.lab_gallery_chat_sender),
    state = state,
    onSendAgain = onSendAgain,
    onLongClick = {},
)
