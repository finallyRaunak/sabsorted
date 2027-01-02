package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.DateLabel
import com.itoolverse.sabsorted.ui.components.PageDots
import com.itoolverse.sabsorted.ui.components.searchMatch
import com.itoolverse.sabsorted.ui.theme.Space

@Composable
internal fun SmallSamples() =
    Panel {
        Column(Modifier.fillMaxWidth().padding(Space.s3), horizontalAlignment = Alignment.CenterHorizontally) {
            DateLabel(stringResource(R.string.lab_gallery_yesterday))
        }
        Wrapped {
            val message = stringResource(R.string.lab_gallery_match)
            val found = stringResource(R.string.lab_gallery_match_found)
            val start = message.indexOf(found)
            Text(
                text = searchMatch(message, listOf(start until start + found.length)),
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            PageDots(count = 3, on = 0)
        }
    }
