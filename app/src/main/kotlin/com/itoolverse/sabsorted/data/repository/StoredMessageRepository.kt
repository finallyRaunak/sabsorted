// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * How many messages are looked at at a time: [pageSize] where most of them are shown, [listPageSize] where a
 * list is searched for the few it shows. After [pagesPerCall] of them a page with something in it is given.
 */
class ListReading(
    val pageSize: Int = 100,
    val pagesPerCall: Int = 20,
    val listPageSize: Int = 500,
)

/**
 * The lists of chats and messages. They show every message the store holds, whether the index is empty, half
 * built, wrong or gone, and hide only what a decision of the person hides.
 *
 * The inbox's All goes down the store by date and shows its first page at once; it never misses a message.
 * Starred and the recycle bin go through the notes. The other lists go through the ids and dates of the store,
 * read once and shared, and one chat through its rows and the messages without one. Of a message without a row,
 * who it is from or to is read first, without its text, and the whole of it only where the list can show it or
 * the person has marked it. What these share can be
 * behind the store or the index until [changes] announces it, and is then read again; while [changes] is not
 * collected, nothing is kept. A pager keeps the list it started with, so a change calls for a new one.
 */
@Suppress("LongParameterList") // What it reads and asks.
class StoredMessageRepository(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    sims: SimCards,
    formatter: NumberFormatter,
    countries: Countries,
    ownNumbers: suspend () -> OwnNumbers,
    /** Each emits when one of the databases may have changed what a list shows. */
    private val observed: List<Flow<Any?>> = observedTables(databases),
    override val importProgress: Flow<ImportProgress>,
    private val reading: ListReading = ListReading(),
    nowMs: () -> Long = System::currentTimeMillis,
) : MessageRepository {
    private val heads = StoreHeads(store)
    private val candidates = Candidates(databases, heads, nowMs)
    private val sources =
        ListSources(databases, store, heads, sims, formatter, countries, forReading(ownNumbers), nowMs)

    override fun chats(
        place: MessagePlace,
        category: Category?,
    ): Pager<ShownChat> {
        val spec = ListSpec.chats(place, category)
        val source =
            when {
                spec.isAllInbox -> StorePages(store, reading.pageSize)
                spec.isBin -> Listed(reading.pageSize) { candidates.noted { it.binned() } ?: candidates.all() }
                else -> Listed(reading.listPageSize) { candidates.all() }
            }
        val rows = ChatPager(place, category)
        return pager(spec, source, rows::newestOfItsChat, ::withPins, rows::isSettled)
    }

    override fun chat(chatKey: String): Pager<ShownMessage> =
        messages(ListSpec.chat(chatKey), Listed(reading.pageSize) { candidates.chat(chatKey) })

    override fun starred(): Pager<ShownMessage> =
        messages(
            ListSpec.starred(),
            Listed(reading.pageSize) { candidates.noted { it.starred() } ?: throw ListUnavailable() },
        )

    override fun changes(): Flow<Unit> =
        merge(heads.watching(store.changes()), candidates.unrowed.watching(observed.merge())).map { }

    private fun messages(
        spec: ListSpec,
        source: StubSource,
    ) = pager(spec, source, { it.message }, { it })

    private fun <T> pager(
        spec: ListSpec,
        source: StubSource,
        take: (ListEntry) -> ShownMessage?,
        finish: suspend (List<ShownMessage>) -> List<T>,
        isSettled: (String, Long) -> Boolean = { _, _ -> false },
    ): Pager<T> {
        val overlay = StoreOverlay(sources, spec, isSettled)
        val walk = ListWalk(overlay, source, SentLaterQueue(sources), reading)
        return ListPager(walk, overlay, spec, reading, take, finish)
    }

    private suspend fun withPins(newest: List<ShownMessage>): List<ShownChat> {
        val keys = newest.map { it.chatKey }
        val pinned =
            if (keys.isEmpty()) {
                emptySet()
            } else {
                readable { databases.user { it.dao().chatDecisions(keys) } }
                    .orEmpty()
                    .filter { it.pinnedAt != null }
                    .mapTo(mutableSetOf()) { it.chatKey }
            }
        return newest.map { ShownChat(it.chatKey, it, it.chatKey in pinned) }
    }
}
