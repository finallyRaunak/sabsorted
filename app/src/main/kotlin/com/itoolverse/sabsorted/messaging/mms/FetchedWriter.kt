// Step 5: the fetched message is written to Android's store as a draft, and moves to the inbox once whole.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.FetchedContent
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

internal class FetchedWriter(
    private val store: FetchedStore,
) {
    /**
     * The id of the message in the inbox, null when the store did not take all of it. What an earlier try left
     * with [writeId] is used when whole and removed when not. [onDraft] is told of a new row before anything
     * else is written to it.
     */
    @Suppress("ReturnCount") // It stops where the store gives no answer, and where the message is there already.
    suspend fun write(
        content: FetchedContent,
        writeId: String,
        isSeen: Boolean,
        onDraft: suspend (Long) -> Unit,
    ): Long? {
        val rows = (store.written(writeId) as? StoreAnswer.Rows)?.value ?: return null
        rows.firstOrNull { it.isInbox }?.let { return it.id }
        val whole = rows.firstOrNull { store.isWhole(it.id, content) }?.id
        val left = rows.filter { it.id != whole }.filterNot { store.deleteDraft(it.id, writeId) }
        // One that cannot be removed is not joined by another.
        val id = whole ?: if (left.isEmpty()) draft(content, writeId, onDraft) else null
        return id?.takeIf { store.moveToInbox(it, writeId, isSeen) }
    }

    private suspend fun draft(
        content: FetchedContent,
        writeId: String,
        onDraft: suspend (Long) -> Unit,
    ): Long? {
        val id = store.insertDraft(content, writeId)
        if (id <= 0) return null
        onDraft(id)
        return id.takeIf { store.fill(it, content) && store.isWhole(it, content) }
    }
}
