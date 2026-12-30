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
 * Which messages show a chat in the list of one place: its newest there, of [category] when one is given. Holds
 * chat keys. A chat is under Archive only while its newest message in the inbox or archive is archived;
 * otherwise it is in the inbox with its archived messages (DATA-12).
 */
internal class ChatPager(
    private val place: MessagePlace,
    private val category: Category?,
) {
    private val sides = HashMap<String, Side>()
    private val given = HashSet<String>()

    /** Whether a message of [chatKey] listed at [listDateMs] can show nothing and change nothing here. */
    fun isSettled(
        chatKey: String,
        listDateMs: Long,
    ): Boolean {
        val side = sides[chatKey]
        val isElsewhere = side != null && side.place != place && listDateMs <= side.listDateMs
        return chatKey in given || isElsewhere
    }

    /** The message [entry] shows its chat with, or null when it shows none. */
    fun newestOfItsChat(entry: ListEntry): ShownMessage? {
        val isUnder = isUnderThisPlace(entry)
        val message = entry.message
        val isWanted = isUnder && message != null && (category == null || message.category == category)
        return message.takeIf { isWanted && given.add(entry.chatKey) }
    }

    private fun isUnderThisPlace(entry: ListEntry): Boolean {
        if (place !in SHOWING) return true
        val known = sides[entry.chatKey]
        // Messages come newest first; should one still come late, the newer of the two decides.
        val side =
            if (known == null || entry.listDateMs > known.listDateMs) {
                Side(entry.place, entry.listDateMs).also { sides[entry.chatKey] = it }
            } else {
                known
            }
        return side.place == place
    }
}
