package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming

/**
 * Whether a code of a message that sync writes may still be owed its sound (DATA-16): unread, incoming, not
 * older than 24 hours, at or after the alert floor and not another app's. Sync writes every other as alerted.
 */
class CodeRing(
    private val floorMs: () -> Long? = { null },
    private val isOthers: suspend (MessageRef) -> Boolean = { false },
    private val clock: () -> Long = { 0 },
) {
    suspend fun mayStillRing(message: StoredMessage): Boolean {
        val latest = maxOf(message.dateMs, message.dateSentMs ?: message.dateMs)
        val isDue = message.box.isIncoming && !message.isRead && latest >= clock() - DAY_MS
        // Cut to the second for a picture message, whose times are kept so.
        val floor =
            floorMs()?.let { if (message.ref.kind == MessageKind.MMS) Math.floorDiv(it, SECOND_MS) * SECOND_MS else it }
        val listed = maxOf(message.dateMs, listDateOf(message.dateMs, message.dateSentMs))
        // Who saved it is asked last, as that is a query of the store.
        return isDue && (floor == null || listed >= floor) && !isOthers(message.ref)
    }

    private companion object {
        const val SECOND_MS = 1_000L
        const val DAY_MS = 24 * 60 * 60 * SECOND_MS
    }
}
