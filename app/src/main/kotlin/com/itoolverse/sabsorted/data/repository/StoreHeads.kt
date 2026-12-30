// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

private const val HEAD_PAGE = 500
private const val NO_THREAD = Long.MIN_VALUE
private const val NO_MARK = Long.MIN_VALUE

/** Newest first as the store pages: by date, then id, then SMS first. */
internal val NEWEST_STUB: Comparator<MessageStub> =
    compareByDescending<MessageStub> { it.dateMs }
        .thenByDescending { it.ref.id }
        .thenBy { it.ref.kind }

/** Kind, id, date, box, thread and party mark of every message, newest first, in as little memory as they take. */
internal class Heads(
    sorted: List<MessageStub>,
) : AbstractList<MessageStub>() {
    private val kinds =
        ByteArray(sorted.size) {
            sorted[it]
                .ref.kind.ordinal
                .toByte()
        }
    private val ids = LongArray(sorted.size) { sorted[it].ref.id }
    private val dates = LongArray(sorted.size) { sorted[it].dateMs }
    private val boxes = ByteArray(sorted.size) { sorted[it].box.ordinal.toByte() }
    private val threads = LongArray(sorted.size) { sorted[it].threadId ?: NO_THREAD }
    private val marks = LongArray(sorted.size) { sorted[it].partyMark ?: NO_MARK }

    override val size: Int get() = ids.size

    // One reading of the store is equal only to itself: comparing them would compare every message.
    override fun equals(other: Any?) = this === other

    override fun hashCode() = System.identityHashCode(this)

    /** Read state and sending time are not held. */
    override fun get(index: Int) =
        MessageStub(
            MessageRef(MessageKind.entries[kinds[index].toInt()], ids[index]),
            dates[index],
            MessageBox.entries[boxes[index].toInt()],
            isRead = false,
            threadId = threads[index].takeIf { it != NO_THREAD },
            partyMark = marks[index].takeIf { it != NO_MARK },
        )
}

/**
 * The heads of the store, shared by the lists. They are read when first needed and kept only while the changes
 * of the store are watched. They are read again after a change was announced, when the highest ids are no
 * longer the ones they were read with, and after a read of the store failed. Until then a message that is new
 * without a higher id, or whose date changed, can be missing from the lists that use them, never from the
 * inbox's All; the change signal, at the latest, corrects it.
 */
internal class StoreHeads(
    private val store: MessageStore,
) {
    val kept = Kept<Heads>()

    suspend fun current(): Heads {
        val highest = store.highestIds().rows()
        return checkNotNull(kept.get(highest) { read() })
    }

    private suspend fun read(): Heads {
        val stubs = MessageKind.entries.flatMap { all(it) }
        return Heads(stubs.sortedWith(NEWEST_STUB))
    }

    private suspend fun all(kind: MessageKind): List<MessageStub> {
        val found = mutableListOf<MessageStub>()
        var after = Long.MIN_VALUE
        do {
            val page = store.stubs(kind, after, HEAD_PAGE).rows()
            found += page
            after = page.lastOrNull()?.ref?.id ?: after
        } while (page.isNotEmpty())
        return found
    }

    private fun <T> StoreAnswer<T>.rows(): T {
        if (this is StoreAnswer.Rows) return value
        kept.changed()
        throw ListUnavailable()
    }
}
