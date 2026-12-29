// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category

/** The newest message that decides which of Inbox and Archive a chat is under. */
private class Side(
    val place: MessagePlace,
    val listDateMs: Long,
)

/**
 * The chats of one place, each by its newest message there, of [category] when one is given. Holds chat keys.
 * A chat is under Archive only while its newest message in the inbox or archive is archived; otherwise it is
 * in the inbox with its archived messages (DATA-12).
 */
internal class ChatPager(
    private val walk: ListWalk,
    private val reading: ListReading,
    private val place: MessagePlace,
    private val category: Category?,
    /** Those of these chat keys that are pinned. */
    private val pinned: suspend (List<String>) -> Set<String>,
) : Pager<ShownChat> {
    private val sides = HashMap<String, Side>()
    private val given = HashSet<String>()

    override suspend fun next(limit: Int): List<ShownChat> {
        val newest = page(walk, reading, limit, ::newestOfItsChat)
        val pins = if (newest.isEmpty()) emptySet() else pinned(newest.map { it.chatKey })
        return newest.map { ShownChat(it.chatKey, it, it.chatKey in pins) }
    }

    private fun newestOfItsChat(message: ShownMessage): ShownMessage? {
        val isWanted = isUnderThisPlace(message) && (category == null || message.category == category)
        return message.takeIf { isWanted && given.add(it.chatKey) }
    }

    private fun isUnderThisPlace(message: ShownMessage): Boolean {
        if (place != MessagePlace.INBOX && place != MessagePlace.ARCHIVE) return true
        val known = sides[message.chatKey]
        // A later one can still come, from a message listed by its sending time.
        val side =
            if (known == null || message.listDateMs > known.listDateMs) {
                Side(message.place, message.listDateMs).also { sides[message.chatKey] = it }
            } else {
                known
            }
        return side.place == place
    }
}
