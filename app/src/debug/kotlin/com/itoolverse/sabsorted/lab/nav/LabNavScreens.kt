// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import com.itoolverse.sabsorted.R

private const val CHATS_SHOWN = 5L
private const val MESSAGES_SHOWN = 3L

/** How the app is kept out of the recent apps view. Two ways, to be compared. */
data class LabRecents(
    /** FLAG_SECURE: no recents picture, and no screenshots either. */
    val secure: Boolean = false,
    /** Android 13 and later: no recents picture, screenshots still work. */
    val noPicture: Boolean = false,
)

data class LabListState(
    val model: Int,
    val recents: LabRecents,
    /** Whether Android offers to leave out the recents picture alone. */
    val canHidePicture: Boolean,
)

/** Not a data class: its toString would print the draft. */
class LabChatState(
    val chatId: Long,
    val model: Int,
    val typedHere: Int,
    val draft: String,
)

class LabChatActions(
    val type: (String) -> Unit = {},
    val openMessage: (Long) -> Unit = {},
    val openNextChat: () -> Unit = {},
)

@Composable
private fun Screen(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun Title(
    text: String,
    tag: String,
) = Text(text = text, modifier = Modifier.testTag(tag), style = MaterialTheme.typography.headlineMedium)

// A screen that is animating out is not resumed, and a tap on it must not change the new stack.
@Composable
private fun Entry(
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag)) { Text(label) }
}

@Composable
private fun Toggle(
    label: String,
    tag: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(tag)
                .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, modifier = Modifier.weight(1f).padding(end = 16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun LabNavListScreen(
    state: LabListState,
    modifier: Modifier = Modifier,
    onOpen: (Long) -> Unit = {},
    onRecents: (LabRecents) -> Unit = {},
) {
    Screen(modifier) {
        Title(stringResource(R.string.lab_nav_list_title), "lab_nav_list_title_text")
        Text(stringResource(R.string.lab_nav_model, state.model), Modifier.testTag("lab_nav_list_model_text"))
        for (chat in 1..CHATS_SHOWN) {
            Entry(
                stringResource(R.string.lab_nav_chat_title, chat),
                "lab_nav_list_chat_${chat}_button",
                dropUnlessResumed { onOpen(chat) },
            )
        }
        Toggle(
            stringResource(R.string.lab_nav_list_secure),
            "lab_nav_list_secure_switch",
            checked = state.recents.secure,
            enabled = true,
        ) { onRecents(state.recents.copy(secure = it)) }
        Toggle(
            stringResource(R.string.lab_nav_list_no_picture),
            "lab_nav_list_nopicture_switch",
            checked = state.recents.noPicture,
            enabled = state.canHidePicture,
        ) { onRecents(state.recents.copy(noPicture = it)) }
    }
}

@Composable
fun LabNavChatScreen(
    state: LabChatState,
    modifier: Modifier = Modifier,
    actions: LabChatActions = LabChatActions(),
) {
    Screen(modifier) {
        Title(stringResource(R.string.lab_nav_chat_title, state.chatId), "lab_nav_chat_title_text")
        Text(stringResource(R.string.lab_nav_model, state.model), Modifier.testTag("lab_nav_chat_model_text"))
        for (message in 1..MESSAGES_SHOWN) {
            Entry(
                stringResource(R.string.lab_nav_chat_open, message),
                "lab_nav_chat_message_${message}_button",
                dropUnlessResumed { actions.openMessage(message) },
            )
        }
        OutlinedTextField(
            value = state.draft,
            onValueChange = actions.type,
            modifier = Modifier.fillMaxWidth().testTag("lab_nav_chat_input_field"),
            label = { Text(stringResource(R.string.lab_nav_chat_input)) },
        )
        Text(
            text = stringResource(R.string.lab_nav_chat_typed_here, state.typedHere),
            modifier = Modifier.testTag("lab_nav_chat_typed_text"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Entry(
            stringResource(R.string.lab_nav_chat_next),
            "lab_nav_chat_next_button",
            dropUnlessResumed { actions.openNextChat() },
        )
    }
}

@Composable
fun LabNavMessageScreen(
    chatId: Long,
    messageId: Long,
    model: Int,
    modifier: Modifier = Modifier,
) {
    Screen(modifier) {
        Title(
            stringResource(R.string.lab_nav_message_title, messageId, chatId),
            "lab_nav_message_title_text",
        )
        Text(stringResource(R.string.lab_nav_model, model), Modifier.testTag("lab_nav_message_model_text"))
        Text(stringResource(R.string.lab_nav_message_body, messageId), Modifier.testTag("lab_nav_message_body_text"))
    }
}
