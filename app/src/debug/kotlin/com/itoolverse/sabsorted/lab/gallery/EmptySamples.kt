package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.EmptyAction
import com.itoolverse.sabsorted.ui.components.EmptyState

@Composable
internal fun EmptySamples() =
    Panel {
        // An empty state fills a screen and scrolls; inside the gallery's own scroll it is as tall as its words.
        val asTall = Modifier.height(IntrinsicSize.Min)
        EmptyState(
            icon = R.drawable.ic_message_square_text,
            title = stringResource(R.string.lab_gallery_no_messages),
            text = stringResource(R.string.lab_gallery_no_messages_text),
            modifier = asTall,
            action =
                EmptyAction(
                    icon = R.drawable.ic_pencil,
                    label = stringResource(R.string.lab_gallery_write),
                    testTag = "lab_gallery_empty_write",
                    onClick = {},
                ),
        )
        EmptyState(
            icon = R.drawable.ic_tag,
            title = stringResource(R.string.lab_gallery_no_offers),
            text = stringResource(R.string.lab_gallery_no_offers_text),
            modifier = asTall,
        )
    }
