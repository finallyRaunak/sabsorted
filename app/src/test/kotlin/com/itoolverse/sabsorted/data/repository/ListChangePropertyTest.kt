// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessagePlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One change between two pages, in made-up worlds. */
class ListChangePropertyTest {
    // Each of [expected] is there once, and nothing is there twice.
    private fun <T> assertNoSkipNoRepeat(
        case: String,
        expected: List<T>,
        found: List<T>,
        allowed: Set<T>,
    ) {
        assertEquals("twice in $case", found.distinct(), found)
        assertTrue("left out of $case: ${expected - found.toSet()}", found.containsAll(expected))
        assertTrue("not of $case: ${found - allowed}", allowed.containsAll(found))
    }

    // One change after the first page of each list. What it did not touch is expected as it was.
    @Test
    fun aChangeBetweenPagesNeitherSkipsNorRepeatsWhatDidNotChange() =
        eachWorld { world, seed ->
            val before = world.made.values.toList()
            val chatKey = key(world.random.nextInt(1, WORLD_SENDERS + 1))
            val lists = repository(world)
            val chat = lists.chat(chatKey)
            val chats = MessagePlace.entries.associateWith { lists.chats(it) }
            val starred = lists.starred()
            val limit = world.random.nextInt(1, 5)
            val firstOfChat = chat.next(limit)
            val firstChats = chats.mapValues { it.value.next(limit) }
            val firstStarred = starred.next(limit)

            val touched = world.change()

            val was = Expected(before, world.blocked)
            val all = before + world.made.values
            val disturbed = touched.map { ref -> all.first { it.ref == ref }.chatKey }.toSet()
            val wasChat = was.chat(chatKey)
            assertNoSkipNoRepeat(
                "one chat, world $seed",
                wasChat.filter { it !in touched },
                (firstOfChat + chat.all(limit)).map { it.handle.ref },
                (wasChat + Expected(world.made.values, world.blocked).chat(chatKey)).toSet(),
            )
            chats.forEach { (place, pager) ->
                assertNoSkipNoRepeat(
                    "chats of $place, world $seed",
                    was.chats(place).map { it.first } - disturbed,
                    (firstChats.getValue(place) + pager.all(limit)).map { it.chatKey },
                    all.map { it.chatKey }.toSet(),
                )
            }
            assertNoSkipNoRepeat(
                "starred, world $seed",
                was.starred().filter { it !in touched },
                (firstStarred + starred.all(limit)).map { it.handle.ref },
                was.starred().toSet(),
            )
        }
}
