package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionSnapshot
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.Likeness
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isLocalNumber
import com.itoolverse.sabsorted.data.identity.isPartUnread
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.identity.likenessOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

/** Messages added in one hold of the lock, so that a new message never waits long. */
internal const val MOST_ADDED = 50

enum class Origin { IMPORT, NEW, REBUILD }

enum class WriteResult {
    WRITTEN,

    /**
     * Written, but the archive marks of a chat could not all be cleared, as the store did not answer. Write the
     * same messages again at the next run.
     */
    UNARCHIVE_PENDING,

    /** Nothing was written. */
    NO_ACCESS,

    /**
     * Nothing was written to derived.db: the store did not answer, or a database was not to be had or has been
     * replaced since the caller read what it goes on from.
     */
    FAILED,
}

/**
 * Writes pages of messages to derived.db. Sorting happens outside [lock]; inside it the page is checked
 * against the rows and notes, notes are matched to it, and the rows are written with the person's decisions
 * applied. No message is read whole inside it.
 */
@Suppress("LongParameterList", "TooManyFunctions") // What it reads, writes and asks, and the steps of it.
class MessageWriter(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val access: SmsAccess,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val decisionWriter: DecisionWriter,
    private val sorting: MessageSorting,
    private val countries: Countries,
    private val formatter: NumberFormatter,
    private val ownNumbers: suspend () -> OwnNumbers,
    private val clock: PhoneClock,
    private val sortedRows: SortedRows = SortedRows { _, _ -> },
    private val codeRing: CodeRing = CodeRing(),
) {
    private val matcher = NoteMatcher(store, ownNumbers, formatter)
    private val added = AddedMessages()

    /**
     * [messages]: at most 500, as just read from the store. [state] is saved with their rows, in one
     * transaction, and only while derived.db holds [from], so that nothing that follows from what was read of
     * one derived.db is written into another.
     */
    suspend fun write(
        messages: List<StoredMessage>,
        origin: Origin,
        state: Map<SyncKey, String> = emptyMap(),
        from: Map<SyncKey, String?> = emptyMap(),
    ): WriteResult {
        require(messages.size <= PAGE) { "A page is at most $PAGE messages" }
        var page = messages.distinctBy { it.ref }
        val mayRing = if (origin == Origin.IMPORT) emptyList() else page.filter { codeRing.mayStillRing(it) }
        val saved = Saved(state, from, mayRing.map { it.ref }.toSet())
        val readAgain = AtomicBoolean(true)
        val rereads = Rereads()
        var attempt: Attempt
        do {
            attempt =
                try {
                    attempt(page, origin, saved, readAgain, rereads)
                } catch (ignored: DatabaseUnavailable) {
                    Attempt(WriteResult.FAILED)
                }
            page = attempt.again
        } while (attempt.result == null)
        val result = checkNotNull(attempt.result)
        val isWritten = result == WriteResult.WRITTEN || result == WriteResult.UNARCHIVE_PENDING
        if (isWritten && origin != Origin.IMPORT &&
            messages.isNotEmpty()
        ) {
            sortedRows.sorted(messages.map { it.ref }.distinct(), origin == Origin.REBUILD)
        }
        return result
    }

    // Sorts the page without the lock, then writes it under it. Without derived.db it is sorted and the archive
    // marks of an arrival are cleared all the same: a message read in later does not do that.
    private suspend fun attempt(
        page: List<StoredMessage>,
        origin: Origin,
        saved: Saved,
        readAgain: AtomicBoolean,
        rereads: Rereads,
    ): Attempt {
        if (!access.isReady()) return Attempt(WriteResult.NO_ACCESS)
        val index = databases.derived { IndexAtStart.of(it, page) } ?: IndexAtStart()
        // Sorting asks only for the word rules, so whether a SIM is abroad is left open here.
        val seen = databases.requireUser { it.snapshot(anyAbroad = false) }
        val sims = countries.remembering()
        val run = SortRun(index.staleMarks, origin == Origin.IMPORT, sims, readAgain)
        val sorted = sorting.sort(page, seen, index.rows, run)
        val taken = Taken(page, sorted, index, seen, sims, rereads)
        // The store is asked for the notes here, so that nobody waits for that at the lock.
        return if (matcher.plan(databases, taken.told, taken.memory, mayAsk = true) == Planned.Silent) {
            Attempt(if (access.isReady()) WriteResult.FAILED else WriteResult.NO_ACCESS)
        } else {
            written(taken, origin, saved)
        }
    }

    // Archive marks go before any row of an arrival is written: after a death in between, the message still
    // has no row and is written again, or the chat is already whole. Outside the lock, as the store is asked
    // about every marked message; the catch-up under the lock places what was cleared.
    private suspend fun written(
        taken: Taken,
        origin: Origin,
        saved: Saved,
    ): Attempt {
        val cleared = origin != Origin.NEW || unarchived(taken)
        var ended: Attempt?
        do {
            val turn = lock.withLock { databases.requireUser { locked(it, taken, saved) } }
            // Doubted messages are read between two turns. Found as they were sorted, they need no new sorting.
            ended =
                if (turn.doubts.isEmpty()) turn else taken.rereads.read(store, ownNumbers(), taken.told, turn.doubts)
        } while (ended == null)
        val attempt = checkNotNull(ended)
        val pending = !cleared && attempt.result == WriteResult.WRITTEN
        return if (pending) Attempt(WriteResult.UNARCHIVE_PENDING) else attempt
    }

    private suspend fun unarchived(taken: Taken): Boolean {
        var complete = true
        arrivedIn(taken, ownNumbers()).forEach { (chatKey, newestMs) ->
            if (!decisionWriter.unarchive(chatKey, newestMs)) complete = false
        }
        return complete
    }

    /**
     * For a restore or an import. Under the lock, [insert] puts at most [MOST_ADDED] messages into Android's
     * store and gives them as the store holds them now; they get their rows before the lock is let go, unsorted,
     * with the person's decisions applied and their code taken as alerted. No chat leaves the archive for them.
     *
     * With [WriteResult.NO_ACCESS], or [WriteResult.FAILED] before [insert] was called, nothing was added.
     * FAILED after it means that the messages are in the store without rows, which the next pass gives them.
     * Sorting is the caller's to ask for, with a rebuild.
     *
     * [insert] must not throw once it has put a message in: it catches that itself and gives what got in, or
     * nothing is noted and those count as new arrivals. It is not cancelled with its caller, so that what got
     * in is always noted. It calls nothing that takes the writer lock, as that would wait for itself. More than
     * [MOST_ADDED] messages are noted and then thrown on, with no rows.
     */
    suspend fun addLocked(insert: suspend () -> List<StoredMessage>): WriteResult =
        lock.withLock {
            if (!access.isReady()) return@withLock WriteResult.NO_ACCESS
            if (!isWritable()) return@withLock WriteResult.FAILED
            val own = ownNumbers()
            added.isBeingAdded = true
            try {
                insertAndWrite(insert, own)
            } finally {
                added.isBeingAdded = false
            }
        }

    // A caller that is cancelled meanwhile must not leave messages in the store that are not noted.
    private suspend fun insertAndWrite(
        insert: suspend () -> List<StoredMessage>,
        own: OwnNumbers,
    ): WriteResult =
        withContext(NonCancellable) {
            // Noted first, so that whatever happens to the rows no sync of this process takes them for new.
            val messages = insert().also { added.note(it, own) }
            check(messages.size <= MOST_ADDED) { "At most $MOST_ADDED messages in one hold" }
            if (messages.isEmpty()) WriteResult.WRITTEN else addRows(messages, own)
        }

    // Asked before anything is inserted: that both databases can be written as things stand.
    private suspend fun isWritable(): Boolean =
        catchUp.runLocked() &&
            databases.user { user ->
                user.dao().info() != null &&
                    databases.derived { it.dao().state(SyncKey.ANY_ABROAD)?.toBooleanStrictOrNull() != null } == true
            } == true

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun addRows(
        messages: List<StoredMessage>,
        own: OwnNumbers,
    ): WriteResult =
        try {
            databases.requireUser { user -> addedRows(user, messages, own) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            WriteResult.FAILED
        }

    private suspend fun addedRows(
        user: UserDatabase,
        messages: List<StoredMessage>,
        own: OwnNumbers,
    ): WriteResult {
        val index = databases.requireDerived { IndexAtStart.of(it, messages) }
        val sorted = messages.map { unsorted(it, own) }
        val seen = user.snapshot(anyAbroad = false)
        val taken = Taken(messages, sorted, index, seen, countries.remembering(), Rereads())
        // A note that waits for its message may need the store asked, which is not done under the lock.
        val planned = matcher.plan(databases, taken.told, taken.memory, mayAsk = false)
        val plan = (planned as? Planned.Ready)?.plan ?: matcher.unlinkOnly(databases, taken.told)
        if (writeNotes(user, plan, taken, emptyMap()) && !catchUp.runLocked()) return WriteResult.FAILED
        databases.requireDerived { derived ->
            val anyAbroad = derived.dao().state(SyncKey.ANY_ABROAD).toBoolean()
            save(user, derived, taken, Saved(emptyMap(), emptyMap()), user.snapshot(anyAbroad))
        }
        return WriteResult.WRITTEN
    }

    /** The next import reads contacts and written-to numbers anew. */
    suspend fun importEnded() = sorting.forgetSenders()

    // One turn at user.db, with a turn at derived.db before and after the transaction on user.db.
    @Suppress("ReturnCount") // Each early answer leaves the page unwritten.
    private suspend fun locked(
        user: UserDatabase,
        taken: Taken,
        saved: Saved,
    ): Attempt {
        if (!access.isReady()) return Attempt(WriteResult.NO_ACCESS)
        if (!catchUp.runLocked()) return Attempt(WriteResult.FAILED)
        val info = user.dao().info()
        // The word rules of another user.db were tried on this page, and their numbers are in it.
        if (info == null || info.generationId != taken.generationId) return Attempt(WriteResult.FAILED)
        // Rows of another user.db were gone by in sorting: it is sorted again, over the rows as they are now.
        if (taken.index.isOfAnother(info.generationId)) return Attempt(again = taken.page)
        val rows = databases.requireDerived { if (saved.follows(it)) it.rowsOf(taken.page) else null }
        if (rows == null) return Attempt(WriteResult.FAILED)
        val own = ownNumbers()
        val told = taken.told
        val notes = user.notesAt(taken.page.map { it.ref })
        val doubts = PageCheck(taken.index.rows, rows).doubts(told, notes, taken.rereads)
        if (doubts.isNotEmpty()) return Attempt(doubts = doubts)
        val plan =
            when (val planned = matcher.plan(databases, told, taken.memory, mayAsk = false)) {
                is Planned.Ready -> planned.plan

                // A note was written since: read what it asks for, without the lock.
                Planned.Unread -> return Attempt(again = taken.page)

                Planned.Silent -> return Attempt(WriteResult.FAILED)
            }
        val changed = writeNotes(user, plan, taken, saved.state)
        if (changed && !catchUp.runLocked()) return Attempt(WriteResult.FAILED)
        return databases.requireDerived { writeRows(user, it, taken, saved) }
    }

    // T1 on user.db: the notes of the page, their countries, and when the import that ends here was.
    private suspend fun writeNotes(
        user: UserDatabase,
        plan: NotePlan,
        taken: Taken,
        state: Map<SyncKey, String>,
    ): Boolean {
        val told = taken.told
        val countryOfSim = simCountries(taken)
        val own = ownNumbers()
        return user.withWriteTransaction {
            val info = checkNotNull(user.dao().info()) { "user.db has no information row" }
            val writes = NoteWrites(user.dao(), info.lastChange + 1, clock.nowMs())
            writes.apply(plan)
            val notes = user.notesAt(told.map { it.message.ref })
            told.forEach { one ->
                val note = writes.reprint(one, notes[one.message.ref], own)
                val country = countryOfSim[one.message.ref] ?: return@forEach
                writes.recordCountry(one, note, country)
            }
            val imported = SyncKey.IMPORT_FINISHED in state && info.importedAt == null
            if (writes.wrote || imported) {
                user.dao().putInfo(
                    info.copy(
                        lastChange = if (writes.wrote) info.lastChange + 1 else info.lastChange,
                        importedAt = if (imported) clock.nowMs() else info.importedAt,
                    ),
                )
            }
            writes.wrote
        }
    }

    // The chats in which these arrived, with the date of the newest. A message the person archived since it
    // arrived brings nothing back, so that writing it once more does not undo that.
    private suspend fun arrivedIn(
        taken: Taken,
        own: OwnNumbers,
    ): Map<String, Long> {
        val notes =
            databases.requireUser {
                if (it.dao().archivedNotes(0, 1).isEmpty()) null else it.notesAt(taken.page.map { one -> one.ref })
            } ?: return emptyMap()
        // One of these may be in the hands of [addLocked] now: its hold is let end, so that it is known. Only
        // then, as an arrival is not to queue for the lock once more for nothing.
        if (added.isBeingAdded) lock.withLock {}
        val keys = KeyMaker(formatter, own)

        fun noteOf(one: Told) = notes[one.message.ref]?.takeIf { isPrintOf(it.exactPrint, one.message, own) }
        val newest = mutableMapOf<String, Long>()
        taken.told
            .filter { it.message.box != MessageBox.DRAFT && noteOf(it)?.archivedAt == null }
            .filterNot { added.has(it.message, own) }
            .forEach { one ->
                val country = noteOf(one)?.country ?: taken.sims.ofSim(one.message.subId)
                newest.merge(keys.chatKey(one.message, country), one.message.dateMs, ::maxOf)
            }
        return newest
    }

    // T2 on derived.db, by the decisions as they are now.
    private suspend fun writeRows(
        user: UserDatabase,
        derived: DerivedDatabase,
        taken: Taken,
        saved: Saved,
    ): Attempt {
        // The answer the rows around this page were placed by. Anything else means a pass is not finished.
        val anyAbroad = derived.dao().state(SyncKey.ANY_ABROAD)?.toBooleanStrictOrNull()
        if (anyAbroad == null || !saved.follows(derived)) return Attempt(WriteResult.FAILED)
        val decisions = user.snapshot(anyAbroad)
        return if (decisions.wordRulesSeq > taken.wordRulesSeq) {
            Attempt(again = taken.page)
        } else {
            save(user, derived, taken, saved, decisions)
            Attempt(WriteResult.WRITTEN)
        }
    }

    @Suppress("LongParameterList") // What the rows are made from.
    private suspend fun save(
        user: UserDatabase,
        derived: DerivedDatabase,
        taken: Taken,
        saved: Saved,
        decisions: DecisionSnapshot,
    ) {
        val page = taken.page
        val notes = user.notesAt(page.map { it.ref })
        val ofSim = page.map { it.subId }.distinct().associateWith { taken.sims.ofSim(it) }
        val own = ownNumbers()
        val keys = KeyMaker(formatter, own)
        databases.requireUserThere()
        derived.withWriteTransaction {
            val old = derived.rowsOf(page)
            val markedStale = derived.dao().staleMarks() != taken.index.staleMarks
            page.zip(taken.sorted).forEach { (message, one) ->
                val ref = message.ref
                val facts = one.factsOver(taken.index.rows[ref], old[ref])
                // Only the note of exactly this message.
                val note = notes[ref]?.takeIf { it.exactPrint == facts.exactPrint }
                val country = note?.country ?: ofSim[message.subId]
                val likeness = old[ref]?.let { likenessTo(it, message, own) } ?: Likeness.OTHER
                val isAllStillRead = old[ref]?.let { isPrintOf(it.exactPrint, message, own) } == true
                val source =
                    RowSource(
                        facts,
                        old[ref],
                        markedStale,
                        note,
                        country,
                        likeness,
                        isAllStillRead,
                        ref in saved.mayRing,
                        added.has(message, own),
                    )
                derived.dao().save(rowFor(message, source, keys, decisions), old[ref], one)
            }
            saved.state.forEach { (key, value) -> derived.dao().putState(key, value) }
        }
    }
}

// Of a row and the message now at its id. Only one with an unread part is compared field by field.
private fun likenessTo(
    row: MessageRow,
    message: StoredMessage,
    own: OwnNumbers,
): Likeness =
    when {
        isPrintOf(row.exactPrint, message, own) -> Likeness.SAME
        !message.isPartUnread() -> Likeness.OTHER
        message.dateMs != row.dateMs || message.box.isIncoming != row.box.isIncoming -> Likeness.OTHER
        else -> likenessOf(row.contentPrints, message, own)
    }
