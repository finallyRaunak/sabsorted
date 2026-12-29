// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/** Both databases as the lists reach them. Each runs its work, or returns null when there is no database. */
interface ListDatabases {
    suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T?

    suspend fun <T> user(work: suspend (UserDatabase) -> T): T?
}

/** How much of the store is read at a time, and in one call once something was found. */
class ListReading(
    val pageSize: Int = 100,
    val pagesPerCall: Int = 20,
)

/**
 * The lists of chats and messages. They show every message the store holds, whether the index is empty, half
 * built, wrong or gone, and hide only what a decision of the person hides.
 */
@Suppress("LongParameterList") // What it reads and asks.
class StoredMessageRepository(
    private val databases: ListDatabases,
    private val store: MessageStore,
    sims: SimCards,
    formatter: NumberFormatter,
    countries: Countries,
    ownNumbers: suspend () -> OwnNumbers,
    /** Each emits when one of the databases may have changed what a list shows. */
    private val observed: List<Flow<Any?>>,
    override val importProgress: Flow<ImportProgress>,
    private val reading: ListReading = ListReading(),
) : MessageRepository {
    private val overlay = StoreOverlay(databases, store, sims, formatter, countries, ownNumbers)

    override fun chats(
        place: MessagePlace,
        category: Category?,
    ): Pager<ShownChat> = ChatPager(walk(ListSpec.chats(place)), reading, place, category, ::pinned)

    override fun chat(chatKey: String): Pager<ShownMessage> = MessagePager(walk(ListSpec.chat(chatKey)), reading)

    override fun starred(): Pager<ShownMessage> = MessagePager(walk(ListSpec.starred()), reading)

    override fun changes(): Flow<Unit> = (observed + store.changes()).merge().map { }

    private fun walk(spec: ListSpec) = ListWalk(overlay, databases, store, spec, reading)

    private suspend fun pinned(chatKeys: List<String>): Set<String> =
        readable { databases.user { it.dao().chatDecisions(chatKeys) } }
            .orEmpty()
            .filter { it.pinnedAt != null }
            .mapTo(mutableSetOf()) { it.chatKey }
}
