// The rules and lists of a file joined to the phone's (DATA-31). What the phone holds, removed or not, wins.
// No message that shows moves to Spam or Blocked by this, not even after a death in between.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.decisions.isShowing
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.WriteResult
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
    val blocksNotTaken: Int = 0,
    val unknown: Int = 0,
)

/** The rows to write, all under one change number. */
private class Plan {
    val senders = mutableListOf<SenderRuleRow>()
    val corrections = mutableListOf<SenderCorrectionRow>()
    val spam = mutableListOf<SpamRuleRow>()
    val chats = mutableListOf<ChatDecisionRow>()
    var blocksNotTaken = 0

    /** Rules with a name this version does not know. */
    var unknown = 0

    val isEmpty get() = senders.isEmpty() && corrections.isEmpty() && spam.isEmpty() && chats.isEmpty()
}

@Suppress("LongParameterList", "TooManyFunctions") // What it reads and writes, and one plan for each table.
internal class RuleMerge(
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val writer: MessageWriter,
    private val rebuild: Rebuild,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
) {
    suspend fun merge(choices: FileChoices): Merged {
        if (!choices.hasRules) return Merged()
        sortAll()
        return lock.withLock {
            ensure(catchUp.runLocked())
            val showing = showingSenders()
            val first = databases.requireUser { planned(it, choices, showing, 0) }
            if (!first.isEmpty) write(choices, showing)
            Merged(first.blocksNotTaken, first.unknown)
        }
    }

    private fun ensure(isThere: Boolean) {
        if (!isThere) throw Halt(RestoreProblem.DATA_UNAVAILABLE)
    }

    // Every message of the phone gets a sorted row first: only one that has a row can be held where it is.
    private suspend fun sortAll() {
        MessageKind.entries.forEach { kind ->
            var after = Long.MIN_VALUE
            while (true) {
                val ids = store.stubs(kind, after, PAGE).orSilent().map { it.ref.id }
                if (ids.isEmpty()) break
                after = ids.last()
                writeMissing(kind, ids)
            }
        }
        ensure(rebuild.run() == PassEnd.CLEAN)
    }

    private suspend fun writeMissing(
        kind: MessageKind,
        ids: List<Long>,
    ) {
        val known = databases.requireDerived { it.dao().rowsAt(kind, ids) }.mapTo(HashSet()) { it.providerId }
        val missing = ids.filterNot(known::contains).map { MessageRef(kind, it) }
        if (missing.isEmpty()) return
        val written = writer.write(store.read(missing).orSilent(), Origin.REBUILD)
        ensure(written == WriteResult.WRITTEN || written == WriteResult.UNARCHIVE_PENDING)
    }

    // The number is taken first and the rows are held by it before anything is written under it: a decision
    // made meanwhile takes a later one, and after a death nothing has moved.
    private suspend fun write(
        choices: FileChoices,
        showing: Set<String>,
    ) {
        val number =
            databases.requireUser { user ->
                user.withWriteTransaction {
                    val info = checkNotNull(user.dao().info())
                    user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
                    info.lastChange + 1
                }
            }
        holdShowing(number)
        databases.requireUser { user ->
            user.withWriteTransaction {
                val plan = planned(user, choices, showing, number)
                plan.senders.forEach { user.dao().upsertSenderRule(it) }
                plan.corrections.forEach { user.dao().upsertCorrection(it) }
                plan.spam.forEach { user.dao().upsertSpamRule(it) }
                plan.chats.forEach { user.dao().upsertChatDecision(it) }
            }
        }
        ensure(catchUp.runLocked())
    }

    private suspend fun showingPages(work: suspend (List<MessageRow>) -> Unit) {
        var after = 0L
        do {
            val rows = databases.requireDerived { it.dao().allRows(after, PAGE) }
            work(rows.filter { it.placement.isShowing })
            after = rows.lastOrNull()?.rowId ?: after
        } while (rows.size == PAGE)
    }

    private suspend fun showingSenders(): Set<String> =
        buildSet { showingPages { rows -> rows.forEach { row -> row.senderKey?.let(::add) } } }

    // held_seq keeps a sender rule from moving a row, rules_seq a word rule. A page in one transaction.
    private suspend fun holdShowing(number: Long) =
        showingPages { rows ->
            databases.requireDerived { derived ->
                derived.withWriteTransaction { rows.forEach { derived.dao().updateRow(it.heldAt(number)) } }
            }
        }

    private suspend fun planned(
        user: UserDatabase,
        choices: FileChoices,
        showing: Set<String>,
        number: Long,
    ): Plan =
        Plan().also { plan ->
            planSenders(plan, user.dao().senderRules(), choices.senders, showing, number)
            planCorrections(plan, user.dao().corrections(), choices.corrections, number)
            planSpam(plan, user.dao().spamRules(), choices.spam, number)
            planChats(plan, user.dao().allChatDecisions(), choices.chats, number)
        }

    private fun planSenders(
        plan: Plan,
        mine: List<SenderRuleRow>,
        theirs: List<BackupRecord.SenderNote>,
        showing: Set<String>,
        number: Long,
    ) {
        val rows = mine.associateByTo(LinkedHashMap()) { it.senderKey to it.list }
        val added = LinkedHashMap<Pair<String, SenderList>, SenderRuleRow>()
        theirs.sortedBy { it.createdAt }.forEach { note ->
            val list = named<SenderList>(note.list) ?: return@forEach run { plan.unknown++ }
            val key = note.senderKey to list
            if (key in rows && key !in added) return@forEach
            // A block takes no notice of what was showing, so one that would hide such a message is left out.
            if (list == SenderList.BLOCKED && note.removedAt == null && note.senderKey in showing) {
                plan.blocksNotTaken++
                return@forEach
            }
            val row = SenderRuleRow(note.senderKey, list, note.createdAt, note.removedAt, number)
            if (note.removedAt == null && !outdoes(row, rows, added)) return@forEach
            rows[key] = row
            added[key] = row
        }
        plan.senders += added.values
    }

    // Blocked and trusted cannot both be live: the later one stays. False when that is the one already there.
    @Suppress("ReturnCount") // Each early answer settles which of two stays.
    private fun outdoes(
        row: SenderRuleRow,
        rows: MutableMap<Pair<String, SenderList>, SenderRuleRow>,
        added: MutableMap<Pair<String, SenderList>, SenderRuleRow>,
    ): Boolean {
        val opposite =
            when (row.list) {
                SenderList.BLOCKED -> SenderList.TRUSTED
                SenderList.TRUSTED -> SenderList.BLOCKED
                else -> return true
            }
        val key = row.senderKey to opposite
        val other = rows[key]?.takeIf { it.removedAt == null } ?: return true
        if (other.createdAt >= row.createdAt) return false
        val ended = SenderRuleRow(other.senderKey, other.list, other.createdAt, row.createdAt, row.changeSeq)
        rows[key] = ended
        added[key] = ended
        return true
    }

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
        theirs.distinctBy { it.chatKey }.forEach { note ->
            val row = rows[note.chatKey]
            val pinned = row?.pinnedAt ?: note.pinnedAt
            val muted = row?.mutedAt ?: note.mutedAt
            if (pinned != row?.pinnedAt || muted != row?.mutedAt) {
                plan.chats += ChatDecisionRow(note.chatKey, pinned, muted, number)
            }
        }
    }
}

private fun MessageRow.heldAt(number: Long) =
    MessageRow(
        rowId,
        kind,
        providerId,
        fingerprint,
        exactPrint,
        recipe,
        chatKey,
        partyMark,
        senderKey,
        keyAssumed,
        dateMs,
        listDateMs,
        box,
        isRead,
        simSubId,
        threadId,
        senderKind,
        messageType,
        senderCheck,
        brandId,
        ruleCategory,
        ruleReason,
        ruleWarnings,
        scamFinding,
        codeProtected,
        codeAlerted,
        wordRuleIds,
        rulesSeq = number,
        heldSeq = number,
        ruleVersion = ruleVersion,
        sortedAt = sortedAt,
        tags = tags,
        category = category,
        reason = reason,
        placement = placement,
        warnings = warnings,
        contentPrints = contentPrints,
    )
