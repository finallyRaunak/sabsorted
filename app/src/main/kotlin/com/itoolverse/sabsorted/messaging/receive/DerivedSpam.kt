package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Which messages are already sorted into Spam. None when the database does not answer soon, or in the reduced
 * state ([isOff]): an alert does not wait for a database.
 */
class DerivedSpam(
    private val databases: DatabaseAccess,
    private val isOff: () -> Boolean = { false },
) {
    suspend fun among(refs: List<MessageRef>): Set<MessageRef> {
        if (isOff()) return emptySet()
        return withTimeoutOrNull(MOST_WAIT_MS) {
            databases.derived { database ->
                refs
                    .groupBy({ it.kind }, { it.id })
                    .flatMap { (kind, ids) -> ids.chunked(MOST_IDS).flatMap { database.dao().rowsAt(kind, it) } }
                    .filter { it.placement == MessagePlace.SPAM }
                    .map { MessageRef(it.kind, it.providerId) }
                    .toSet()
            }
        }.orEmpty()
    }

    private companion object {
        const val MOST_WAIT_MS = 1_000L

        // Under SQLite's limit of values in one query on the oldest Android.
        const val MOST_IDS = 500
    }
}
