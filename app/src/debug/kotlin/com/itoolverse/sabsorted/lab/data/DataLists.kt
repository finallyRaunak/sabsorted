// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which messages each list holds, read the way a screen reads it.

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.Candidates
import com.itoolverse.sabsorted.data.repository.ListReading
import com.itoolverse.sabsorted.data.repository.ListSources
import com.itoolverse.sabsorted.data.repository.ListSpec
import com.itoolverse.sabsorted.data.repository.ListUnavailable
import com.itoolverse.sabsorted.data.repository.ListWalk
import com.itoolverse.sabsorted.data.repository.Listed
import com.itoolverse.sabsorted.data.repository.MessageRepository
import com.itoolverse.sabsorted.data.repository.Pager
import com.itoolverse.sabsorted.data.repository.ShownChat
import com.itoolverse.sabsorted.data.repository.StoreOverlay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 100

/** [places] holds a message once for each time a list gave it. [failed] counts lists that could not be read. */
internal class ListsRead(
    val places: Map<MessagePlace, List<MessageRef>>,
    val chatsInTwoLists: Int,
    val failed: Int,
)

internal fun interface ListReader {
    suspend fun read(): ListsRead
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
 * Inbox and Archive: the chats of both lists, then every message of each such chat. Spam, Blocked and the bin
 * show one message for each chat, so their messages are gone through with the walk the repository itself
 * uses, and count only where their chat is in that list.
 */
internal class AppLists(
    private val repository: MessageRepository,
    private val sources: ListSources,
) : ListReader {
    private var failed = 0

    override suspend fun read(): ListsRead =
        coroutineScope {
            // While changes are watched the lists keep what they read of the store, as under a screen.
            val watching = launch { repository.changes().collect {} }
            try {
                readAll()
            } finally {
                watching.cancel()
            }
        }

    private suspend fun readAll(): ListsRead {
        failed = 0
        val places = MessagePlace.entries.associateWith { mutableListOf<MessageRef>() }
        val inbox = chatsOf(MessagePlace.INBOX).map { it.chatKey }
        val archive = chatsOf(MessagePlace.ARCHIVE).map { it.chatKey }
        (inbox + archive).distinct().forEach { chatKey ->
            listed { everything(repository.chat(chatKey)) }.forEach { places.getValue(it.place) += it.handle.ref }
        }
        listOf(MessagePlace.SPAM, MessagePlace.BLOCKED, MessagePlace.BIN).forEach { place ->
            val shownChats = chatsOf(place).mapTo(HashSet()) { it.chatKey }
            listed { walk(place) }.forEach { (ref, chatKey) ->
                if (chatKey in shownChats) places.getValue(place) += ref
            }
        }
        return ListsRead(places, inbox.intersect(archive.toSet()).size, failed)
    }

    private suspend fun chatsOf(place: MessagePlace): List<ShownChat> = listed { everything(repository.chats(place)) }

    private suspend fun <T> listed(read: suspend () -> List<T>): List<T> =
        try {
            read()
        } catch (ignored: ListUnavailable) {
            failed++
            emptyList()
        }

    private suspend fun walk(place: MessagePlace): List<Pair<MessageRef, String>> {
        val spec = ListSpec.chats(place, null)
        val candidates = Candidates(sources.databases, sources.heads)
        val source =
            Listed(PAGE_SIZE) {
                if (spec.isBin) candidates.noted { it.binned() } ?: candidates.all() else candidates.all()
            }
        val overlay = StoreOverlay(sources, spec)
        val walk = ListWalk(overlay, sources.databases, source, ListReading())
        val found = mutableListOf<Pair<MessageRef, String>>()
        overlay.begin()
        while (true) {
            val entry = walk.next(mayRead = true) ?: break
            found += entry.ref to entry.chatKey
        }
        return found
    }
}
