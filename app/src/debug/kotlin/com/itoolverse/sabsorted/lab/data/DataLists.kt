// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which messages each list holds, read the way a screen reads it.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.Candidates
import com.itoolverse.sabsorted.data.repository.ListEntry
import com.itoolverse.sabsorted.data.repository.ListReading
import com.itoolverse.sabsorted.data.repository.ListSources
import com.itoolverse.sabsorted.data.repository.ListSpec
import com.itoolverse.sabsorted.data.repository.ListUnavailable
import com.itoolverse.sabsorted.data.repository.ListWalk
import com.itoolverse.sabsorted.data.repository.Listed
import com.itoolverse.sabsorted.data.repository.MessageRepository
import com.itoolverse.sabsorted.data.repository.Pager
import com.itoolverse.sabsorted.data.repository.SentLaterQueue
import com.itoolverse.sabsorted.data.repository.ShownChat
import com.itoolverse.sabsorted.data.repository.StoreOverlay
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 100

/**
 * [places] holds a message once for each time a list gave it. [failed] counts lists that could not be read.
 * [unsorted] are those a list gave as not yet sorted.
 */
internal class ListsRead(
    val places: Map<MessagePlace, List<MessageRef>>,
    /** Also those that one list gave twice. */
    val chatsInTwoLists: Int,
    val failed: Int,
    val unsorted: Set<MessageRef> = emptySet(),
)

/** How often one of [chats] comes again. */
internal fun listedTwice(chats: List<String>): Int = chats.size - chats.toSet().size

/** What either walk gave, and twice what one walk gave twice. */
internal fun <T, K> joined(
    first: List<T>,
    second: List<T>,
    key: (T) -> K,
): List<T> {
    val times = first.groupingBy(key).eachCount()
    val again = mutableMapOf<K, Int>()
    // Of the second walk only what goes beyond the first.
    return first + second.filter { one -> again.merge(key(one), 1, Int::plus)!! > (times[key(one)] ?: 0) }
}

internal fun interface ListReader {
    /** With [everyChat] the showing messages are read chat by chat, else all at once. */
    suspend fun read(everyChat: Boolean): ListsRead
}

/** All pages of [pager]. */
internal suspend fun <T> everything(
    pager: Pager<T>,
    pageSize: Int = PAGE_SIZE,
): List<T> {
    val all = mutableListOf<T>()
    do {
        val page = pager.next(pageSize)
        all += page
    } while (page.isNotEmpty())
    return all
}

/**
 * The chats of every list are asked of the repository. Spam, Blocked and the bin show one message for each
 * chat, so their messages are gone through with the walk the repository itself uses, and count only where
 * their chat is in that list. The messages of Inbox and Archive are asked of each chat, as its screen does.
 * A chat's screen reads every message that has no row, so with many of those missing that would not end:
 * then these two are walked too.
 */
internal class AppLists(
    private val repository: MessageRepository,
    private val sources: ListSources,
) : ListReader {
    private var failed = 0

    override suspend fun read(everyChat: Boolean): ListsRead =
        coroutineScope {
            // While changes are watched the lists keep what they read of the store, as under a screen.
            val watching = launch { repository.changes().collect {} }
            try {
                readAll(everyChat)
            } finally {
                watching.cancel()
            }
        }

    private suspend fun readAll(everyChat: Boolean): ListsRead {
        failed = 0
        val places = MessagePlace.entries.associateWith { mutableListOf<MessageRef>() }
        val inbox = chatsOf(MessagePlace.INBOX).map { it.chatKey }
        val archive = chatsOf(MessagePlace.ARCHIVE).map { it.chatKey }
        var chatsTwice = listedTwice(inbox + archive)
        val showing = (inbox + archive).toSet()
        val unsorted = mutableSetOf<MessageRef>()
        showingMessages(showing, everyChat).forEach { (place, ref, isUnsorted) ->
            places.getValue(place) += ref
            if (isUnsorted) unsorted += ref
        }
        listOf(MessagePlace.SPAM, MessagePlace.BLOCKED, MessagePlace.BIN).forEach { place ->
            val listedChats = chatsOf(place).map { it.chatKey }
            chatsTwice += listedTwice(listedChats)
            val shownChats = listedChats.toSet()
            // The walk of the inbox and archive gives both, that of another place its own alone.
            listed { walk(place) }.forEach {
                if (it.chatKey in shownChats) places.getValue(place) += it.ref
                if (it.isUnsorted()) unsorted += it.ref
            }
        }
        return ListsRead(places, chatsTwice, failed, unsorted)
    }

    // Those of the inbox and archive: where each is listed and whether it is given as not yet sorted.
    private suspend fun showingMessages(
        chats: Set<String>,
        everyChat: Boolean,
    ): List<Triple<MessagePlace, MessageRef, Boolean>> =
        if (everyChat) {
            chats.flatMap { chatKey ->
                listed { everything(repository.chat(chatKey)) }.map {
                    Triple(it.place, it.handle.ref, it.category == null)
                }
            }
        } else {
            listed { walk(MessagePlace.INBOX) }
                .filter { it.chatKey in chats }
                .map { Triple(it.place, it.ref, it.isUnsorted()) }
        }

    private fun ListEntry.isUnsorted() = message != null && message.category == null

    private suspend fun chatsOf(place: MessagePlace): List<ShownChat> = listed { everything(repository.chats(place)) }

    private suspend fun <T> listed(read: suspend () -> List<T>): List<T> =
        try {
            read()
        } catch (ignored: ListUnavailable) {
            failed++
            emptyList()
        }

    // The walk of a list of chats reads of a chat without rows only what can show it. What is behind that is read
    // when the chat is opened, and here by a second walk that reads every message.
    private suspend fun walk(place: MessagePlace): List<ListEntry> {
        val spec = ListSpec.chats(place, null)
        return joined(walk(spec), walk(everyMessageOf(spec))) { it.ref }
    }

    private suspend fun walk(spec: ListSpec): List<ListEntry> {
        val candidates = Candidates(sources.databases, sources.heads, sources.nowMs)
        val source =
            Listed(PAGE_SIZE) {
                if (MessagePlace.BIN in
                    spec.places
                ) {
                    candidates.noted { it.binned() } ?: candidates.all()
                } else {
                    candidates.all()
                }
            }
        val overlay = StoreOverlay(sources, spec)
        val walk = ListWalk(overlay, source, SentLaterQueue(sources.store), ListReading())
        val found = mutableListOf<ListEntry>()
        overlay.begin()
        while (true) {
            val entry = walk.next { true } ?: break
            found += entry
        }
        return found
    }
}

// Only a list of chats leaves messages out, and no other list holds those of a whole place. The constructor is
// private, so it is reached for here, and a unit test fails should it change.
private fun everyMessageOf(chats: ListSpec): ListSpec =
    ListSpec::class.java
        .getDeclaredConstructor(
            Set::class.java,
            MessagePlace::class.java,
            Category::class.java,
            String::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        .newInstance(chats.places, null, null, null, false)
