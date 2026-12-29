// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * Where the person can be. Ids only: a key is saved with the activity and names the saved state of
 * its screen, so it must never hold anything of a message. Keys stay data classes, since that name
 * comes from toString and has to be the same in a later process.
 */
@Serializable
sealed interface LabNavKey : NavKey

@Serializable
data object LabChatList : LabNavKey

@Serializable
data class LabChat(
    val chatId: Long,
) : LabNavKey

@Serializable
data class LabMessage(
    val chatId: Long,
    val messageId: Long,
) : LabNavKey

/** The made-up store: every chat and message from 1 to this is there, and nothing else. */
const val LAB_MAX_ID = 1_000_000L

private fun isThere(id: Long?) = id != null && id in 1..LAB_MAX_ID

/**
 * The screens a link asks for, the list first. Null when nothing was asked: no ids, or an old
 * intent that recents hands over again. A chat that is not there ends at the list; a message that
 * is not there ends at its chat.
 */
fun linkStack(
    chatId: Long?,
    messageId: Long?,
    fromHistory: Boolean = false,
): List<LabNavKey>? =
    when {
        fromHistory || (chatId == null && messageId == null) -> null
        chatId == null || !isThere(chatId) -> listOf(LabChatList)
        messageId == null || !isThere(messageId) -> listOf(LabChatList, LabChat(chatId))
        else -> listOf(LabChatList, LabChat(chatId), LabMessage(chatId, messageId))
    }

/** A link that has arrived and is not on screen yet, as numbers for the saved state. */
fun savedLink(stack: List<LabNavKey>): LongArray =
    when (val last = stack.last()) {
        LabChatList -> longArrayOf()
        is LabChat -> longArrayOf(last.chatId)
        is LabMessage -> longArrayOf(last.chatId, last.messageId)
    }

fun restoredLink(saved: LongArray?): List<LabNavKey>? = saved?.let { linkStack(it.getOrNull(0) ?: -1, it.getOrNull(1)) }
