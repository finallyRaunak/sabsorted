// The rules and lists of a file joined to the phone's (DATA-31). What the phone holds, removed or not, wins.
// No message that shows moves to Spam by this, not even after a death in between. A block does move it.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.SenderCorrectionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category

/** What of the file's rules was not taken. */
internal class Merged(
    val unknown: Int = 0,
)

private val SHOWING = listOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

/** The rows to write, all under one change number. */
private class Plan {
    val senders = mutableListOf<SenderRuleRow>()
    val corrections = mutableListOf<SenderCorrectionRow>()
    val spam = mutableListOf<SpamRuleRow>()
    val chats = mutableListOf<ChatDecisionRow>()

    /** Rules with a name this version does not know. */
    var unknown = 0

    val isEmpty get() = senders.isEmpty() && corrections.isEmpty() && spam.isEmpty() && chats.isEmpty()

    val blockedSenders: Int
        get() =
            senders
                .filter { it.list == SenderList.BLOCKED && it.removedAt == null }
                .distinctBy { it.senderKey }
                .size
}

@Suppress("TooManyFunctions") // One plan for each table.
internal class RuleMerge(
    private val phone: RestorePhone,
    private val data: RestoreData,
) {
    /**
     * A row this phone has for a sender and list is never replaced by a file's, not even a removed one. An entry
     * that an earlier restore recorded as the loser of blocked against trusted is such a row, so a later file
     * with a newer entry for it changes nothing.
     *
     * Blocks are taken also where messages show: the person made them. How many senders are newly blocked is
     * counted in the state of restore [operationId], with the rules themselves.
     */
    suspend fun merge(
        choices: FileChoices,
        operationId: Long,
    ): Merged {
        if (!choices.hasRules) return Merged()
        writeMissingRows(phone, data)
        val first = data.databases.requireUser { planned(it, choices, 0) }
        if (!first.isEmpty) write(choices, operationId)
        return Merged(first.unknown)
    }

    private fun ensure(isThere: Boolean) {
        if (!isThere) throw Halt(RestoreProblem.DATA_UNAVAILABLE)
    }

    private suspend fun write(
        choices: FileChoices,
        operationId: Long,
    ) {
        do {
            val words = data.databases.requireUser { it.wordRulesSeq() }
            ensure(data.rebuild() == PassEnd.CLEAN)
            val isWritten = data.lock.withLock { writeLocked(choices, operationId, words) }
        } while (!isWritten)
    }

    // False when the person made a word rule since [words], which the rows were not yet tried on. The number is
    // taken in the same step as that is seen: a rule made from here on takes a later one, and is still tried.
    // The rows are held by it before anything is written under it, so that after a death nothing has moved.
    private suspend fun writeLocked(
        choices: FileChoices,
        operationId: Long,
        words: Long,
    ): Boolean {
        ensure(data.catchUp.runLocked())
        val taken = data.databases.requireUser { reserve(it, words) } ?: return false
        val (generation, number) = taken
        data.databases.requireDerived { it.dao().holdAll(SHOWING, number) }
        data.databases.requireUser { user ->
            user.withWriteTransaction {
                val info = user.dao().info()
                ensure(info != null && info.generationId == generation && info.lastChange >= number)
                val plan = planned(user, choices, number)
                plan.senders.forEach { user.dao().upsertSenderRule(it) }
                plan.corrections.forEach { user.dao().upsertCorrection(it) }
                plan.spam.forEach { user.dao().upsertSpamRule(it) }
                plan.chats.forEach { user.dao().upsertChatDecision(it) }
                user.restores().addBlocked(operationId, plan.blockedSenders)
            }
        }
        ensure(data.catchUp.runLocked())
        return true
    }

    // The generation and a new change number of it, or null.
    private suspend fun reserve(
        user: UserDatabase,
        words: Long,
    ): Pair<String, Long>? =
        user.withWriteTransaction {
            if (user.wordRulesSeq() != words) {
                null
            } else {
                val info = checkNotNull(user.dao().info())
                user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
                info.generationId to info.lastChange + 1
            }
        }

    private suspend fun UserDatabase.wordRulesSeq() = snapshot(anyAbroad = false).wordRulesSeq

    private suspend fun planned(
        user: UserDatabase,
        choices: FileChoices,
        number: Long,
    ): Plan =
        Plan().also { plan ->
            planSenders(plan, user.dao().senderRules(), choices.senders, number)
            planCorrections(plan, user.dao().corrections(), choices.corrections, number)
            planSpam(plan, user.dao().spamRules(), choices.spam, number)
            planChats(plan, user.dao().allChatDecisions(), choices.chats, number)
        }

    private fun planSenders(
        plan: Plan,
        mine: List<SenderRuleRow>,
        theirs: List<BackupRecord.SenderNote>,
        number: Long,
    ) {
        val rows = mine.associateByTo(LinkedHashMap()) { it.senderKey to it.list }
        val added = LinkedHashMap<Pair<String, SenderList>, SenderRuleRow>()
        theirs.sortedBy { it.createdAt }.forEach { note ->
            val list = named<SenderList>(note.list) ?: return@forEach run { plan.unknown++ }
            val key = note.senderKey to list
            // A row of this phone stays as it is and holds the file's back: also a removed one, and one that lost to
            // its opposite in an earlier restore.
            if (key in rows && key !in added) return@forEach
            var row = SenderRuleRow(note.senderKey, list, note.createdAt, note.removedAt, number)
            if (row.removedAt == null) row = settled(row, rows, added)
            rows[key] = row
            added[key] = row
        }
        plan.senders += added.values
    }

    // Blocked and trusted cannot both be live: the later choice counts, and the other is written as removed.
    @Suppress("ReturnCount") // Each early answer settles which of two stays.
    private fun settled(
        row: SenderRuleRow,
        rows: MutableMap<Pair<String, SenderList>, SenderRuleRow>,
        added: MutableMap<Pair<String, SenderList>, SenderRuleRow>,
    ): SenderRuleRow {
        val opposite =
            when (row.list) {
                SenderList.BLOCKED -> SenderList.TRUSTED
                SenderList.TRUSTED -> SenderList.BLOCKED
                else -> return row
            }
        val key = row.senderKey to opposite
        val other = rows[key]?.takeIf { it.removedAt == null } ?: return row
        if (other.createdAt >= row.createdAt) return row.removedAt(other.createdAt)
        val ended = SenderRuleRow(other.senderKey, other.list, other.createdAt, row.createdAt, row.changeSeq)
        rows[key] = ended
        added[key] = ended
        return row
    }

    private fun SenderRuleRow.removedAt(at: Long) = SenderRuleRow(senderKey, list, createdAt, at, changeSeq)

    private fun planCorrections(
        plan: Plan,
        mine: List<SenderCorrectionRow>,
        theirs: List<BackupRecord.CorrectionNote>,
        number: Long,
    ) {
        val known = mine.mapTo(HashSet()) { it.senderKey to it.createdAt }
        val added =
            theirs.mapNotNull { note ->
                val category = named<Category>(note.category) ?: return@mapNotNull null.also { plan.unknown++ }
                if (!known.add(note.senderKey to note.createdAt)) return@mapNotNull null
                SenderCorrectionRow(note.senderKey, category, note.createdAt, note.removedAt, number)
            }
        val senders = added.mapTo(HashSet()) { it.senderKey }
        (mine + added).filter { it.senderKey in senders }.groupBy { it.senderKey }.values.forEach { rows ->
            val inTime = rows.sortedBy { it.createdAt }
            inTime.forEachIndexed { at, row ->
                val next = inTime.getOrNull(at + 1)
                val isNew = row.changeSeq == number && row in added
                val ended =
                    if (row.removedAt == null && next != null) {
                        SenderCorrectionRow(row.senderKey, row.category, row.createdAt, next.createdAt, number)
                    } else {
                        row.takeIf { isNew }
                    }
                if (ended != null) plan.corrections += ended
            }
        }
    }

    private fun planSpam(
        plan: Plan,
        mine: List<SpamRuleRow>,
        theirs: List<BackupRecord.SpamNote>,
        number: Long,
    ) {
        val known = mine.mapTo(HashSet()) { it.ruleType to it.value }
        theirs.forEach { note ->
            val type = named<SpamRuleType>(note.ruleType) ?: return@forEach run { plan.unknown++ }
            if (known.add(type to note.value)) {
                plan.spam += SpamRuleRow(0, type, note.value, note.createdAt, note.removedAt, number)
            }
        }
    }

    private fun planChats(
        plan: Plan,
        mine: List<ChatDecisionRow>,
        theirs: List<BackupRecord.ChatNote>,
        number: Long,
    ) {
        val rows = mine.associateBy { it.chatKey }
        // A row of this phone wins, also an empty one: the person unpinned or unmuted.
        theirs
            .distinctBy { it.chatKey }
            .filter { it.chatKey !in rows && (it.pinnedAt != null || it.mutedAt != null) }
            .forEach { plan.chats += ChatDecisionRow(it.chatKey, it.pinnedAt, it.mutedAt, number) }
    }
}
