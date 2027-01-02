package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.DateLabel
import com.itoolverse.sabsorted.ui.components.MessageBubble
import com.itoolverse.sabsorted.ui.components.MessageLink
import com.itoolverse.sabsorted.ui.components.SendState
import com.itoolverse.sabsorted.ui.components.Tag
import com.itoolverse.sabsorted.ui.components.TagKind
import com.itoolverse.sabsorted.ui.theme.Space
import com.itoolverse.sabsorted.ui.theme.tones

/** The chat the design draws. */
@Composable
internal fun BubbleSamples() =
    Column(
        modifier = Modifier.background(MaterialTheme.tones.page).padding(Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        DateLabel(stringResource(R.string.lab_gallery_chat_today), Modifier.align(Alignment.CenterHorizontally))
        Received()
        Sent()
    }

@Composable
private fun Received() {
    val kartly = stringResource(R.string.lab_gallery_name_kartly)
    val bank = stringResource(R.string.lab_gallery_chat_bank)
    MessageBubble(
        text = stringResource(R.string.lab_gallery_chat_book),
        time = "8:55",
        mine = false,
        sender = stringResource(R.string.lab_gallery_chat_sender),
        onLongClick = {},
    )
    MessageBubble(
        text = stringResource(R.string.lab_gallery_chat_code),
        time = "9:40",
        mine = false,
        sender = kartly,
        sim = 1,
        onLongClick = {},
        below = { LoginCode() },
    )
    MessageBubble(
        text = stringResource(R.string.lab_gallery_chat_debit),
        time = "9:12",
        mine = false,
        sender = bank,
        sim = 1,
        onLongClick = {},
        onWhy = {},
        whyLabel = stringResource(R.string.lab_gallery_why_money),
        tags = { Tag(TagKind.DEBIT, stringResource(R.string.lab_gallery_debit)) },
    )
    val text = stringResource(R.string.lab_gallery_chat_link)
    val dead = text.indexOf(stringResource(R.string.lab_gallery_chat_dead))
    MessageBubble(
        text = text,
        time = "7:15",
        mine = false,
        sender = bank,
        links = listOf(MessageLink(dead, text.length, off = true)),
        onLongClick = {},
        tags = { Tag(TagKind.WARNING, stringResource(R.string.lab_gallery_suspicious)) },
    )
}

@Composable
private fun LoginCode() =
    Column {
        val purpose = stringResource(R.string.lab_gallery_login)
        val until = stringResource(R.string.lab_gallery_login_until)
        Text(
            text =
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(purpose) }
                    append(" $until")
                },
            modifier = Modifier.padding(top = Space.s2),
            style = MaterialTheme.typography.bodyMedium,
        )
        SampleCode(Modifier.padding(top = Space.s1))
    }

@Composable
private fun Sent() {
    MessageBubble(
        text = stringResource(R.string.lab_gallery_chat_cafe),
        time = "8:41",
        mine = true,
        state = SendState.DELIVERED,
        onLongClick = {},
        picture = { SamplePicture(described = false) },
        pictureDescription = stringResource(R.string.lab_gallery_cups),
    )
    Outgoing(R.string.lab_gallery_chat_cake, "9:41", SendState.SENDING)
    Outgoing(R.string.lab_gallery_chat_seven, "8:57", SendState.SENT)
    MessageBubble(
        text = stringResource(R.string.lab_gallery_chat_pickup),
        time = "9:38",
        mine = true,
        state = SendState.FAILED,
        failedReason = stringResource(R.string.lab_gallery_no_signal),
        onLongClick = {},
        onRetry = {},
    )
    Outgoing(R.string.lab_gallery_chat_floor, "9:36", SendState.UNKNOWN)
}

@Composable
private fun Outgoing(
    text: Int,
    time: String,
    state: SendState,
) = MessageBubble(stringResource(text), time, mine = true, state = state, onLongClick = {})

/** A drawing in place of a photo. A bubble speaks for its picture itself, so there it is not [described]. */
@Composable
internal fun SamplePicture(
    modifier: Modifier = Modifier,
    inset: Dp = Space.s6,
    described: Boolean = true,
) {
    val tone = MaterialTheme.tones.due
    Box(modifier.background(tone.fill), propagateMinConstraints = true) {
        Icon(
            painter = painterResource(R.drawable.lab_gallery_cups),
            contentDescription = if (described) stringResource(R.string.lab_gallery_cups) else null,
            modifier = Modifier.padding(inset),
            tint = tone.ink,
        )
    }
}
