// The rows of derived.db that may hold a code that has not sounded.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessageRef

/** A row by its message and the date of that message. */
data class CodeRow(
    val ref: MessageRef,
    val dateMs: Long,
)

/** Nothing here throws. */
interface CodeRows {
    /**
     * Unread incoming messages protected as a code and not `code_alerted`, listed since [sinceMs], or above the
     * given ids.
     */
    suspend fun unalerted(
        sinceMs: Long,
        aboveSms: Long,
        aboveMms: Long,
    ): List<CodeRow>

    /** Sets `code_alerted` of the message with this id and date, if it has a row. */
    suspend fun setAlerted(
        ref: MessageRef,
        dateMs: Long,
    )
}

class DerivedCodeRows(
    private val databases: DatabaseAccess,
) : CodeRows {
    override suspend fun unalerted(
        sinceMs: Long,
        aboveSms: Long,
        aboveMms: Long,
    ): List<CodeRow> =
        databases
            .derived { it.dao().unalertedCodes(sinceMs, aboveSms, aboveMms) }
            .orEmpty()
            .map { CodeRow(MessageRef(it.kind, it.providerId), it.dateMs) }

    override suspend fun setAlerted(
        ref: MessageRef,
        dateMs: Long,
    ) {
        databases.derived { it.dao().setCodeAlerted(ref.kind, ref.id, dateMs) }
    }
}
