package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.warningsFrom
import com.itoolverse.sabsorted.data.decisions.wordRuleIds
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.Reason
import com.itoolverse.sabsorted.parser.Warning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the rows of derived.db say of these messages, each given with its date: a row of another date is of a
 * message that had the same id before. None when the database does not answer soon, or in the reduced state
 * ([isOff]): an alert does not wait for a database.
 */
class DerivedMarks(
    private val databases: DatabaseAccess,
    private val isOff: () -> Boolean = { false },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    suspend fun of(messages: Map<MessageRef, Long>): Map<MessageRef, SortedAs> {
        if (isOff()) return emptyMap()
        // On its own: the opening of a database cannot be cancelled, and may wait for a migration.
        val lookUp = scope.async { read(messages) }
        return withTimeoutOrNull(MOST_WAIT_MS) { lookUp.await() }.orEmpty()
    }

    private suspend fun read(messages: Map<MessageRef, Long>) =
        databases
            .derived { database ->
                messages.keys
                    .groupBy({ it.kind }, { it.id })
                    .flatMap { (kind, ids) -> ids.chunked(MOST_IDS).flatMap { database.dao().rowsAt(kind, it) } }
                    .filter { messages[MessageRef(it.kind, it.providerId)] == it.dateMs }
                    .associate { MessageRef(it.kind, it.providerId) to says(it) }
            }.orEmpty()

    private fun says(row: MessageRow): SortedAs {
        val isSpam = row.placement == MessagePlace.SPAM
        return SortedAs(
            isSpam = isSpam,
            isWordSpam = isSpam && row.reason == Reason.USER_SPAM_RULE && wordRuleIds(row).isNotEmpty(),
            isScam = Warning.POSSIBLE_SCAM in warningsFrom(row.warnings),
            isCode = row.codeProtected,
        )
    }

    private companion object {
        const val MOST_WAIT_MS = 1_000L

        // Under SQLite's limit of values in one query on the oldest Android.
        const val MOST_IDS = 500
    }
}
