// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.Category
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every list of made-up worlds against what was worked out from the whole world. */
class ListPropertyTest {
    private suspend fun assertLists(
        world: World,
        case: String,
    ) {
        val expected = Expected(world.made.values, world.blocked)
        val lists = repository(world)
        val limit = world.random.nextInt(1, 7)
        // Every place as All, and one of them as a tab.
        val tab = MessagePlace.entries.random(world.random)
        val shown = mutableMapOf<MessagePlace, List<String>>()
        for (place in MessagePlace.entries) {
            val tabs = if (place == tab) listOf(Category.entries.random(world.random)) else emptyList()
            for (category in listOf(null) + tabs) {
                val chats = lists.chats(place, category).all(limit).map { it.chatKey to it.newest.handle.ref }
                assertEquals("$category chats of $place, $case", expected.chats(place, category), chats)
                if (category == null) shown[place] = chats.map { it.first }
            }
        }
        val inBoth = shown.getValue(MessagePlace.INBOX).intersect(shown.getValue(MessagePlace.ARCHIVE).toSet())
        assertEquals("in the inbox and in Archive, $case", emptySet<String>(), inBoth)
        // Each chat opens to its messages, so every chat that a list shows opens to the one it shows.
        for (chatKey in expected.chatKeys) {
            val chat = lists.chat(chatKey).all(limit).map { it.handle.ref }
            assertEquals("chat ${expected.chatKeys.indexOf(chatKey)}, $case", expected.chat(chatKey), chat)
        }
        val starred = lists.starred().all(limit).map { it.handle.ref }
        assertEquals("starred, $case", expected.starred(), starred)
    }

    @Test
    fun everyListHoldsExactlyWhatTheStoreAndTheNotesSayOnceAndNewestFirst() =
        eachWorld { world, seed ->
            assertLists(world, "world $seed")
            // And as after an import, in some of them.
            if (seed % WORLD_ALSO_INDEXED == 0) {
                world.indexAll()
                assertLists(world, "world $seed with every row")
            }
        }
}
