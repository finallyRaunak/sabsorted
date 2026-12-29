// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a person sees in every list, on the whole app as KeeperWorld wires it.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.parser.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

private const val PAGE = 50

/** One message as a list shows it, without its text. */
internal data class Line(
    val id: Long,
    val place: MessagePlace,
    val category: Category?,
    val isStarred: Boolean,
    val isRead: Boolean,
    val isPinned: Boolean = false,
)

private fun line(
    message: ShownMessage,
    isPinned: Boolean = false,
) = Line(message.handle.ref.id, message.place, message.category, message.isStarred, message.isRead, isPinned)

/** A time after every message a test starts with, and before those that arrive later. */
internal const val DECIDING_TIME = MADE_UP_TIME + 100 * 60_000L

internal suspend fun KeeperWorld.importAll() {
    assertEquals(ImportEnd.FINISHED, import.run())
    phone.now = DECIDING_TIME
}

/** A message that is received now, as the app takes it in. */
internal suspend fun KeeperWorld.receive(message: StoredMessage) {
    phone.now = message.dateMs
    assertEquals(PassEnd.CLEAN, sync.onMessageStored(message.ref))
}

/** derived.db is deleted, and the next start reads the messages in again. */
internal suspend fun KeeperWorld.rebuildFromNothing() {
    loseDerived()
    val first = startup.run()
    assertEquals(emptySet<Any>(), first.failed)
    assertTrue("an import is due", first.isImportDue)
    assertEquals(ImportEnd.FINISHED, import.run())
    assertEquals(emptySet<Any>(), startup.run().failed)
}

/** The newest message of each chat in [place]. */
internal suspend fun KeeperWorld.chatsIn(
    place: MessagePlace,
    category: Category? = null,
): List<Long> = lists.chats(place, category).all(PAGE).map { it.newest.handle.ref.id }

/** The messages of the chat that are in the inbox or archive. */
internal suspend fun KeeperWorld.chatLines(chatKey: String): List<Line> = lists.chat(chatKey).all(PAGE).map(::line)

internal suspend fun KeeperWorld.found(
    typed: String,
    filter: SearchFilter = SearchFilter(),
): List<Long> {
    val search = StoredSearchRepository(keeper, store, phone) { OwnNumbers() }
    val ids = mutableListOf<Long>()
    var position: SearchPosition? = null
    do {
        val page = search.search(typed, filter, position, PAGE)
        ids += page.messages.map { it.handle.ref.id }
        position = page.next
    } while (position != null)
    return ids
}

/** Every list of chats, every chat, the starred messages and a search. */
internal suspend fun KeeperWorld.everyList(): Map<String, List<Line>> {
    val shown = mutableMapOf<String, List<Line>>()
    val keys = mutableSetOf<String>()
    for (place in MessagePlace.entries) {
        for (category in listOf(null) + Category.entries) {
            val chats = lists.chats(place, category).all(PAGE)
            keys += chats.map { it.chatKey }
            shown["$place $category"] = chats.map { line(it.newest, it.isPinned) }
        }
    }
    keys.sorted().forEachIndexed { index, key -> shown["chat $index"] = chatLines(key) }
    shown["starred"] = lists.starred().all(PAGE).map(::line)
    shown["search"] = found("made").map { Line(it, MessagePlace.INBOX, null, false, false) }
    return shown
}
