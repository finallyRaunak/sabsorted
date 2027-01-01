// "Delete old codes": old codes move to the recycle bin, from where they can come back (OTP-7).

package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.ValueName
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category

private val SHOWING = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

internal class OldCodes(
    private val parts: RemovalParts,
    private val conditions: Conditions,
) {
    /**
     * Nothing where the clock may be wrong: a code of a minute ago could pass for a day old. Nothing while a
     * restore is unfinished: the stars and take-outs it brings may not be on their messages yet.
     */
    @Suppress("ReturnCount") // Each early answer moves nothing.
    suspend fun bin() {
        if (conditions.settings()?.deleteOldCodes != true || !parts.access.isReady()) return
        if (conditions.isRestoring()) return
        val phone = conditions.phone() ?: return
        if (conditions.isHeld(phone) || !parts.catchUp.run()) return
        var after = 0L
        var isMore = true
        while (isMore) {
            val rows = parts.databases.requireDerived { it.dao().allRows(after, PAGE) }
            val codes = rows.filter(::mayBeOldCode)
            if (codes.isNotEmpty()) binThose(withReadCode(codes))
            after = rows.lastOrNull()?.rowId ?: after
            isMore = rows.size == PAGE
        }
    }

    // The rules and the person both say it is a code: one only moved there stays, and so does one of a contact's
    // chat that stays in People.
    private fun mayBeOldCode(row: MessageRow): Boolean =
        row.category == Category.OTP && row.ruleCategory == Category.OTP && row.ruleVersion != 0 &&
            row.placement in SHOWING && row.box.isIncoming && isOld(row.dateMs)

    private fun isOld(dateMs: Long) = dateMs < parts.time.nowMs() - DAY_MS

    private suspend fun withReadCode(rows: List<MessageRow>): List<MessageRow> {
        val values = parts.databases.requireDerived { it.dao().values(rows.map { row -> row.rowId }) }
        val read =
            values
                .filter { it.name == ValueName.CODE && !it.textValue.isNullOrBlank() }
                .mapTo(mutableSetOf()) { it.rowId }
        return rows.filter { it.rowId in read }
    }

    // By the store and the notes as they are now.
    private suspend fun binThose(rows: List<MessageRow>) {
        val refs = rows.map { MessageRef(it.kind, it.providerId) }
        val stored = parts.store.read(refs) as? StoreAnswer.Rows ?: return
        val messages = stored.value.associateBy { it.ref }
        val kept = keptByThePerson(rows)
        val own = parts.ownNumbers()
        val handles =
            rows.mapNotNull { row ->
                val ref = MessageRef(row.kind, row.providerId)
                messages[ref]
                    ?.takeIf { isReadAndOld(it) && ref !in kept && isExactPrintOf(row.exactPrint, it, own) }
                    ?.let { MessageHandle(ref, row.exactPrint) }
            }
        if (handles.isNotEmpty()) parts.bin(handles)
    }

    private fun isReadAndOld(message: StoredMessage) = message.isRead && isOld(message.dateMs)

    // Starred, taken out of the bin before, or in it: also by a note that waits for its message to be found.
    private suspend fun keptByThePerson(rows: List<MessageRow>): Set<MessageRef> =
        parts.databases.requireUser { user ->
            val at =
                rows.groupBy { it.kind }.flatMap { (kind, ofKind) ->
                    user.dao().notesAt(kind, ofKind.map { it.providerId })
                }
            val waiting = user.dao().notesByFingerprint(rows.map { it.fingerprint }).filter { it.providerId == null }
            val keptAt = at.filter { it.isKept }.mapTo(mutableSetOf()) { it.kind to it.providerId }
            val keptPrints = waiting.filter { it.isKept }.mapTo(mutableSetOf()) { it.fingerprint }
            rows
                .filter { (it.kind to it.providerId) in keptAt || it.fingerprint in keptPrints }
                .mapTo(mutableSetOf()) { MessageRef(it.kind, it.providerId) }
        }

    private val MessageDecisionRow.isKept
        get() = starredAt != null || keptAt != null || binAt != null
}
