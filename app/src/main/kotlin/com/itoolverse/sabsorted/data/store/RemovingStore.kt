// The one delete of a person's message, for "Delete forever" and the emptying of the recycle bin (DATA-22).

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage

private const val MILLIS_IN_SECOND = 1_000L

/** Columns of a picture message's row that a delete names and that a message as read does not carry. */
internal val GUARD_COLUMNS = listOf("msg_box", "m_type", "tr_id", "m_id", "ct_l")

/** The values of [GUARD_COLUMNS] as the row held them. Nothing for an SMS. They may quote a message. */
class RowGuard(
    val values: Map<String, String?> = emptyMap(),
) {
    override fun toString() = "RowGuard(hidden)"
}

/**
 * Deletes from Android's store. Every call checks the SMS role and the permission first, blocks no lock of ours
 * and throws nothing.
 */
interface RemovingStore {
    /** What else of the row a delete has to name. Read before the message is, so that any later change counts. */
    suspend fun guard(ref: MessageRef): RowGuard?

    /**
     * Deletes the row of [message] only while it still holds what was read, by one condition on the collection
     * address: through a message's own address Android ignores the condition. True when that one row went.
     */
    suspend fun delete(
        message: StoredMessage,
        guard: RowGuard,
    ): Boolean
}

/**
 * The condition and its values. "=" never matches an empty value, so an empty one is asked for as empty. A value
 * that was read differently from how it is stored matches nothing, and then nothing is deleted.
 */
internal fun removalSelection(
    message: StoredMessage,
    guard: RowGuard,
): Pair<String, List<String>> {
    val arguments = mutableListOf<String>()

    fun holds(
        column: String,
        value: String?,
    ) = if (value.isNullOrEmpty()) {
        "($column IS NULL OR $column='')"
    } else {
        arguments += value
        "$column=?"
    }
    val id = "_id=${message.ref.id}"
    val conditions =
        if (message.ref.kind == MessageKind.SMS) {
            val address = message.parties.firstOrNull()?.address
            listOf(id, "date=${message.dateMs}", holds("address", address), holds("body", message.body))
        } else {
            // The table of picture messages counts in seconds.
            listOf(id, "date=${message.dateMs / MILLIS_IN_SECOND}") +
                GUARD_COLUMNS.map { holds(it, guard.values[it]) }
        }
    return conditions.joinToString(" AND ") to arguments
}
