// A page as the writer takes it up, before the lock, and what is to be saved with its rows.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.isLocalNumber
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase

/** What derived.db held of a page then, nothing where it was not to be had. */
internal class IndexAtStart(
    val staleMarks: Long = 0,
    val rows: Map<MessageRef, MessageRow> = emptyMap(),
    private val generationId: String? = null,
) {
    /** Whether there were rows, of a user.db other than the one of [current]. */
    fun isOfAnother(current: String) = rows.isNotEmpty() && generationId != current

    companion object {
        suspend fun of(
            derived: DerivedDatabase,
            page: List<StoredMessage>,
        ) = IndexAtStart(
            derived.dao().staleMarks(),
            derived.rowsOf(page),
            derived.dao().state(SyncKey.GENERATION_ID),
        )
    }
}

/** [state] goes into derived.db with the rows, and only while it holds [from]. */
internal class Saved(
    val state: Map<SyncKey, String>,
    private val from: Map<SyncKey, String?>,
    /** Those whose code may still be owed its sound: none of an import's (DATA-16). */
    val mayRing: Set<MessageRef> = emptySet(),
) {
    suspend fun follows(derived: DerivedDatabase) = from.all { (key, value) -> derived.dao().state(key) == value }
}

internal class Taken(
    val page: List<StoredMessage>,
    val sorted: List<SortedMessage>,
    val index: IndexAtStart,
    decisions: DecisionSnapshot,
    val sims: CountryOfSim,
    val rereads: Rereads,
) {
    val wordRulesSeq = decisions.wordRulesSeq
    val generationId = decisions.generationId
    val told = page.zip(sorted) { message, one -> Told(message, one.facts.exactPrint, one.facts.fingerprint) }
    val memory = StoreMemory()
}

/** The notes at these ids, whatever message each is of. */
internal suspend fun UserDatabase.notesAt(refs: List<MessageRef>): Map<MessageRef, MessageDecisionRow> =
    refs
        .groupBy { it.kind }
        .flatMap { (kind, ofKind) -> dao().notesAt(kind, ofKind.map { it.id }) }
        .associateBy { MessageRef(it.kind, checkNotNull(it.providerId)) }

// For messages with a number written without a country code: the SIM's country, where it can be known.
internal suspend fun simCountries(taken: Taken): Map<MessageRef, String> =
    taken.page
        .filter { message -> message.parties.any { isLocalNumber(it.address) } }
        .mapNotNull { message -> taken.sims.ofSim(message.subId)?.let { message.ref to it } }
        .toMap()
