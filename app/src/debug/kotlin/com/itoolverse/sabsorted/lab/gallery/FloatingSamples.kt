package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.FloatingAction
import com.itoolverse.sabsorted.ui.components.GoTopButton
import com.itoolverse.sabsorted.ui.components.MainButton
import com.itoolverse.sabsorted.ui.components.SearchButton

/** The three buttons side by side. On a screen they come and go with the list. */
@Composable
internal fun FloatingSamples() =
    Panel {
        Wrapped {
            SearchButton(onClick = {})
            MainButton(
                FloatingAction(
                    icon = R.drawable.ic_pencil,
                    label = stringResource(R.string.lab_gallery_new_message),
                    testTag = "lab_gallery_fab_write",
                    onClick = {},
                ),
            )
            GoTopButton(onClick = {})
        }
    }
