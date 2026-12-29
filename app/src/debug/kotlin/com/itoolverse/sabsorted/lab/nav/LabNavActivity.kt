// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.itoolverse.sabsorted.ui.theme.SabSortedTheme
import dagger.hilt.android.AndroidEntryPoint

private const val EXTRA_CHAT = "chat"
private const val EXTRA_MESSAGE = "message"
private const val PENDING_LINK = "pending_link"

internal const val RECENTS_PREFERENCES = "lab_nav"
private const val SECURE = "secure"
private const val NO_PICTURE = "no_picture"

/**
 * A link to a chat, or to one message in it. The data makes links to different places different
 * intents, which extras alone do not: without it one alert's PendingIntent would take over
 * another's. The flags hand it to the screen that is already open instead of adding a second one.
 */
fun labNavIntent(
    context: Context,
    chatId: Long,
    messageId: Long? = null,
): Intent =
    Intent(context, LabNavActivity::class.java)
        .setData("sabsorted-lab://nav/$chatId/${messageId ?: ""}".toUri())
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        ).putExtra(EXTRA_CHAT, chatId)
        .apply { if (messageId != null) putExtra(EXTRA_MESSAGE, messageId) }

/** What a tap on an alert would fire. */
fun labNavPendingIntent(
    context: Context,
    chatId: Long,
    messageId: Long,
): PendingIntent =
    PendingIntent.getActivity(
        context,
        0,
        labNavIntent(context, chatId, messageId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

// An extra of another type reads as -1, which is nowhere.
private fun Intent.id(name: String): Long? = if (hasExtra(name)) getLongExtra(name, -1) else null

private fun Intent.linkStack(): List<LabNavKey>? =
    linkStack(id(EXTRA_CHAT), id(EXTRA_MESSAGE), flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)

/** The navigation experiment: Navigation 3 with a list, a chat and a message. */
@AndroidEntryPoint
class LabNavActivity : ComponentActivity() {
    private val drafts: LabDraftsViewModel by viewModels()

    // A link that arrived while the activity was there, until the screens have taken it.
    private var newLink by mutableStateOf<List<LabNavKey>?>(null)
    private var recents by mutableStateOf(LabRecents())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Before the first frame, so that no picture is ever taken without it.
        val preferences = getSharedPreferences(RECENTS_PREFERENCES, MODE_PRIVATE)
        apply(LabRecents(preferences.getBoolean(SECURE, false), preferences.getBoolean(NO_PICTURE, false)))
        // Only a first start follows its intent. Later the saved screens say where the person was.
        val first = if (savedInstanceState == null) intent.linkStack() else null
        newLink = restoredLink(savedInstanceState?.getLongArray(PENDING_LINK))
        setContent {
            SabSortedTheme {
                LabNavHost(first)
            }
        }
    }

    // setIntent is left alone: a restored activity goes by its saved screens, not by an intent.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.linkStack()?.let { newLink = it }
    }

    // A link can arrive and the activity be recreated before a frame has shown it.
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        newLink?.let { outState.putLongArray(PENDING_LINK, savedLink(it)) }
    }

    private fun apply(wanted: LabRecents) {
        recents = wanted
        if (wanted.secure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(!wanted.noPicture)
    }

    private fun change(wanted: LabRecents) {
        getSharedPreferences(RECENTS_PREFERENCES, MODE_PRIVATE).edit(commit = true) {
            putBoolean(SECURE, wanted.secure)
            putBoolean(NO_PICTURE, wanted.noPicture)
        }
        apply(wanted)
    }

    // rememberNavBackStack takes its first keys as varargs; there are three at most.
    @Suppress("SpreadOperator")
    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun LabNavHost(first: List<LabNavKey>?) {
        // A restored stack wins over what is passed here.
        val backStack = rememberNavBackStack(*(first ?: listOf(LabChatList)).toTypedArray())
        LaunchedEffect(newLink) {
            newLink?.let {
                // In one step: the display may not see an empty stack.
                Snapshot.withMutableSnapshot {
                    backStack.clear()
                    backStack.addAll(it)
                }
                newLink = null
            }
        }
        // Lets a script find the screens by their test tags.
        Box(Modifier.semantics { testTagsAsResourceId = true }) {
            NavDisplay(
                backStack = backStack,
                // The saved state holder comes first: the ViewModels save their state through it.
                entryDecorators =
                    listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                entryProvider = screens(backStack),
            )
        }
    }

    private fun screens(backStack: MutableList<NavKey>) =
        entryProvider<NavKey> {
            // Two equal keys would share one ViewModel and one saved state, so none is added twice.
            fun open(key: LabNavKey) {
                if (key !in backStack) backStack.add(key)
            }
            entry<LabChatList> {
                val model = hiltViewModel<LabListViewModel>()
                val canHidePicture = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                LabNavListScreen(
                    LabListState(model.number, recents, canHidePicture),
                    onOpen = { open(LabChat(it)) },
                    onRecents = ::change,
                )
            }
            entry<LabChat> { key -> ChatEntry(key.chatId, ::open) }
            entry<LabMessage> { key ->
                val model =
                    hiltViewModel<LabMessageViewModel, LabMessageViewModel.Factory> {
                        it.create(key.chatId, key.messageId)
                    }
                LabNavMessageScreen(model.chatId, model.messageId, model.number)
            }
        }

    @Composable
    private fun ChatEntry(
        chatId: Long,
        open: (LabNavKey) -> Unit,
    ) {
        val model = hiltViewModel<LabChatViewModel, LabChatViewModel.Factory> { it.create(chatId) }
        LabNavChatScreen(
            LabChatState(model.chatId, model.number, model.typedHere, drafts.text(model.chatId)),
            actions =
                LabChatActions(
                    type = {
                        drafts.type(model.chatId, it)
                        model.typed(it.length)
                    },
                    openMessage = { open(LabMessage(model.chatId, it)) },
                    openNextChat = { if (model.chatId < LAB_MAX_ID) open(LabChat(model.chatId + 1)) },
                ),
        )
    }
}
