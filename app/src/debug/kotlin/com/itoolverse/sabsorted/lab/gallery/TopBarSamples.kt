package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.BackTopBar
import com.itoolverse.sabsorted.ui.components.ChatTopBar
import com.itoolverse.sabsorted.ui.components.MainTopBar
import com.itoolverse.sabsorted.ui.components.SelectTopBar
import com.itoolverse.sabsorted.ui.components.TopBarAction

// The bars sit in the middle of a page here, so none leaves room for the status bar.
private val NoInsets = WindowInsets(0, 0, 0, 0)

@Composable
internal fun TopBarSamples() =
    Panel {
        Captioned(R.string.lab_gallery_top_main) {
            MainTopBar(stringResource(R.string.lab_gallery_messages), insets = NoInsets)
        }
        Captioned(R.string.lab_gallery_top_back) {
            BackTopBar(stringResource(R.string.lab_gallery_settings), onBack = {}, insets = NoInsets)
        }
        Captioned(R.string.lab_gallery_top_business) {
            val name = stringResource(R.string.lab_gallery_name_nila)
            ChatTopBar(
                avatar = AvatarLook.Business(name),
                name = name,
                about = stringResource(R.string.lab_gallery_code_nila),
                onBack = {},
                onSender = {},
                insets = NoInsets,
            ) {
                Options("business")
            }
        }
        Captioned(R.string.lab_gallery_top_person) {
            val name = stringResource(R.string.lab_gallery_name_rohan)
            ChatTopBar(
                avatar = AvatarLook.Person(name),
                name = name,
                about = stringResource(R.string.lab_gallery_mobile),
                onBack = {},
                onSender = {},
                insets = NoInsets,
            ) {
                TopBarAction(
                    icon = R.drawable.ic_phone,
                    label = stringResource(R.string.lab_gallery_call),
                    testTag = "lab_gallery_chat_call",
                    onClick = {},
                )
                Options("person")
            }
        }
        Captioned(R.string.lab_gallery_top_selecting) { SelectTopBar(count = 3, onStop = {}, insets = NoInsets) }
    }

@Composable
private fun Options(chat: String) =
    TopBarAction(
        icon = R.drawable.ic_ellipsis,
        label = stringResource(R.string.lab_gallery_options),
        testTag = "lab_gallery_chat_options_$chat",
        onClick = {},
    )
