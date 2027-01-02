package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.ChatMenu
import com.itoolverse.sabsorted.ui.components.ChatMenuPanel
import com.itoolverse.sabsorted.ui.components.ConfirmContent
import com.itoolverse.sabsorted.ui.components.ConfirmDialog
import com.itoolverse.sabsorted.ui.components.MenuEntry
import com.itoolverse.sabsorted.ui.components.TextOnlyButton
import com.itoolverse.sabsorted.ui.components.UndoHost
import com.itoolverse.sabsorted.ui.components.UndoMessage
import com.itoolverse.sabsorted.ui.components.showUndo
import com.itoolverse.sabsorted.ui.theme.Space
import kotlinx.coroutines.launch

private const val SELECTED = 3

@Composable
private fun cannotReturn() = pluralStringResource(R.plurals.lab_gallery_sheet_cannot_return, SELECTED, SELECTED)

@Composable
private fun movedToBin() = pluralStringResource(R.plurals.component_moved_to_bin, SELECTED, SELECTED)

@Composable
internal fun DialogSamples() =
    Panel {
        Box(Modifier.padding(horizontal = Space.s6)) {
            ConfirmContent(
                title = stringResource(R.string.lab_gallery_sheet_delete_title),
                text = cannotReturn(),
                confirmLabel = stringResource(R.string.lab_gallery_sheet_delete),
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

@Composable
internal fun DialogOpener() {
    var open by rememberSaveable { mutableStateOf(false) }
    Wrapped {
        TextOnlyButton(
            stringResource(R.string.lab_gallery_sheet_open_dialog),
            { open = true },
            testTag = "lab_gallery_open_dialog",
        )
    }
    if (open) {
        ConfirmDialog(
            title = stringResource(R.string.lab_gallery_sheet_delete_title),
            text = cannotReturn(),
            confirmLabel = stringResource(R.string.lab_gallery_sheet_delete),
            onConfirm = { open = false },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun menuEntries(prefix: String = "lab_gallery_menu") =
    listOf(
        entry(R.drawable.ic_star, R.string.lab_gallery_sheet_star, "star", prefix),
        entry(R.drawable.ic_bell_off, R.string.lab_gallery_sheet_mute, "mute", prefix),
        entry(R.drawable.ic_archive, R.string.lab_gallery_sheet_archive, "archive", prefix),
        entry(R.drawable.ic_ban, R.string.lab_gallery_sheet_block, "block", prefix),
    )

@Composable
private fun entry(
    icon: Int,
    label: Int,
    tag: String,
    prefix: String,
) = MenuEntry(icon, stringResource(label), "${prefix}_$tag") {}

@Composable
internal fun MenuSamples() =
    Panel {
        Box(Modifier.padding(horizontal = Space.s6)) { ChatMenuPanel(menuEntries()) }
    }

@Composable
internal fun MenuOpener() {
    var open by remember { mutableStateOf(false) }
    Wrapped {
        Box {
            TextOnlyButton(
                stringResource(R.string.lab_gallery_sheet_open_menu),
                { open = true },
                testTag = "lab_gallery_open_menu",
            )
            // Their own tags: the drawn menu above has the same words.
            ChatMenu(open, { open = false }, menuEntries("lab_gallery_opened_menu"))
        }
    }
}

@Composable
internal fun UndoSamples() =
    Panel {
        Box(Modifier.padding(horizontal = Space.s3)) {
            UndoMessage(movedToBin(), stringResource(R.string.component_undo_move), onUndo = {})
        }
    }

@Composable
internal fun UndoOpener() {
    val host = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val message = movedToBin()
    val undo = stringResource(R.string.component_undo_move)
    Wrapped {
        TextOnlyButton(
            stringResource(R.string.lab_gallery_sheet_open_undo),
            { scope.launch { host.showUndo(message, undo) } },
            testTag = "lab_gallery_open_undo",
        )
    }
    UndoHost(host)
}
