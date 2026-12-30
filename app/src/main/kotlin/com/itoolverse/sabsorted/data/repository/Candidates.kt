// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Where a list looks for its messages: down the store by date, or through a list of them made beforehand.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.RowKey
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.user.NotedMessage
import com.itoolverse.sabsorted.data.user.UserDao
import java.util.BitSet

private const val KEY_PAGE = 500

/** The next messages to look at, newest first. [taken] moves past them, once they are dealt with. */
internal class StubBatch(
    val stubs: List<MessageStub>,
    val isLast: Boolean,
    val taken: () -> Unit,
)

internal fun interface StubSource {
    suspend fun next(): StubBatch
}

/** Down the store by date, a page at a time: nothing has to be read before the first. */
internal class StorePages(
    private val store: MessageStore,
    private val size: Int,
) : StubSource {
    private var position = StorePosition()

    override suspend fun next(): StubBatch {
        val page = store.newestStubs(position, size) as? StoreAnswer.Rows ?: throw ListUnavailable()
        val value = page.value
        return StubBatch(value.stubs, value.isLast || value.stubs.isEmpty()) { position = value.next }
    }
}

/** Through the list that [make] gives when first asked, which the pager keeps. */
internal class Listed(
    private val size: Int,
    private val make: suspend () -> List<MessageStub>,
) : StubSource {
    private var list: List<MessageStub>? = null
    private var at = 0

    override suspend fun next(): StubBatch {
        val all = list ?: make().also { list = it }
        val end = minOf(at + size, all.size)
        return StubBatch(all.subList(at, end), end == all.size) { at = end }
    }
}

/** The lists made beforehand. */
internal class Candidates(
    private val databases: DatabaseAccess,
    private val heads: StoreHeads,
    private val nowMs: () -> Long,
) {
    /** The positions in the heads that no row counts for. Old once derived.db changed. */
    val unrowed = Kept<BitSet>()

    suspend fun all(): List<MessageStub> = heads.current()

    /**
     * The chat's rows and every message whose row does not say its chat by itself, recent picture messages among
     * them; all messages when the index cannot say. A row
     * that went since the second was worked out leaves its message out until that change is announced.
     */
    suspend fun chat(chatKey: String): List<MessageStub> {
        val all = heads.current()
        val without = unrowed.get(all) { withoutRow(all) }
        val rows = without?.let { keys { dao, after -> dao.chatRowKeys(chatKey, after, KEY_PAGE) } }
        if (without == null || rows == null) return all
        val inChat = rows.mapTo(HashSet()) { MessageRef(it.kind, it.providerId) }
        val moved = heads.moved
        val picked = all.indices.filter { without[it] || all[it].ref in inChat || all[it].ref in moved }.toIntArray()
        return object : AbstractList<MessageStub>() {
            override val size get() = picked.size

            override fun get(index: Int) = all[picked[index]]
        }
    }

    /** The messages that notes name, newest first, or null when user.db cannot say. */
    suspend fun noted(ask: suspend (UserDao) -> List<NotedMessage>): List<MessageStub>? =
        readable { databases.user { ask(it.dao()) } }
            ?.map {
                MessageStub(MessageRef(it.kind, it.providerId), it.dateMs, MessageBox.UNKNOWN, isRead = false)
            }?.sortedWith(NEWEST_STUB)

    // Without a row that says its chat by itself: these are candidates of every chat, and the list reads them.
    private suspend fun withoutRow(all: List<MessageStub>): BitSet? {
        val rows = keys { dao, after -> dao.rowKeys(after, KEY_PAGE) } ?: return null
        val byMessage = rows.associateBy { MessageRef(it.kind, it.providerId) }
        val without = BitSet(all.size)
        val now = nowMs()
        all.forEachIndexed { index, stub ->
            val row = byMessage[stub.ref]
            without[index] =
                row == null ||
                !saysChat(stub, row.dateMs, row.box, row.threadId, row.partyMark, row.isRead, now)
        }
        return without
    }

    private suspend fun keys(
        page: suspend (com.itoolverse.sabsorted.data.derived.ListDao, Long) -> List<RowKey>,
    ): List<RowKey>? {
        val found = mutableListOf<RowKey>()
        var after = 0L
        do {
            val rows = readable { databases.derived { page(it.lists(), after) } } ?: return null
            found += rows
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == KEY_PAGE)
        return found
    }
}
