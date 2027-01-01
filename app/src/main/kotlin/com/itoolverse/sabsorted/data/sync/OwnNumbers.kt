package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/** Picture messages read at a time, and rewritten in one turn at the lock; reading one hashes its parts. */
private const val AT_ONCE = 100

/** This phone's numbers by SIM, as the phone tells them now. Null when it cannot. */
fun interface OwnNumberSource {
    suspend fun current(): Map<Int, String>?
}

/** What a walk renames by. */
private class Change(
    val own: OwnNumbers,
    val keys: KeyMaker,
    /** Each way a chat key was made before. */
    val formerKeys: List<KeyMaker>,
    /** Whether all that was ever own still is: then no chat keeps an old key, and its marks move. */
    val onlyAdds: Boolean,
)

private fun changeOf(
    state: PhoneState,
    formatter: NumberFormatter,
): Change {
    val own = state.toOwnNumbers()
    val former = state.earlierOwnNumbers.map { OwnNumbers(it) } + OwnNumbers()
    return Change(
        own,
        KeyMaker(formatter, own),
        former.map { KeyMaker(formatter, it) },
        state.earlierOwnNumbers.all { it.all(own::isOwn) },
    )
}

/** The chat keys one message may be under, and the one it has now. */
private class Renamed(
    val ref: MessageRef,
    val formerKeys: Set<String>,
    val chatKey: String,
    /** The row of this message, null without one. */
    val rowId: Long?,
    val rowKey: String?,
)

/** The numbers that prints and chat keys of picture messages go by. */
fun PhoneState.toOwnNumbers() = OwnNumbers(ownNumbers.values, earlierOwnNumbers)

/**
 * This phone's own number is left out of the chat key and the exact print of a picture message. A change of it
 * begins with one save: the new numbers, the set there was among the earlier ones, and that the change is not
 * finished. A print made by any of those sets stays good, so no stored print is made anew. What is left to do
 * is to give rows their new chat key and to move pins and group mutes there. Until that is all done the mark
 * stays, and the next run does it first.
 *
 * A number that the phone does not tell stays known. SMS are not touched: nothing of theirs hangs on it.
 *
 * [onRenamed] is called after a change that may have moved marks to new chat keys, with no lock held.
 */
@Suppress("LongParameterList") // What it reads, writes and asks.
class OwnNumberChange(
    private val source: OwnNumberSource,
    private val settings: PhoneStateRepository,
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val countries: Countries,
    private val formatter: NumberFormatter,
    private val onRenamed: () -> Unit = {},
) {
    // One change at a time, so that none takes away the mark while another has added to it.
    private val turn = Mutex()

    /** Ends what an earlier run left, then asks the phone. A source that fails changes nothing. */
    suspend fun run(): PassEnd {
        val left = apply(emptyMap())
        var told: Map<Int, String>? = null
        guarded {
            told = source.current()
            PassEnd.CLEAN
        }
        return told?.let { left and apply(it) } ?: left
    }

    /** [numbers] by SIM, also as the person typed them. Those of other SIMs stay. */
    suspend fun apply(numbers: Map<Int, String>): PassEnd =
        run {
            var isRenaming = false
            try {
                turn.withLock {
                    guarded {
                        val isBegun = lock.withLock { begin(numbers.filterValues { it.isNotBlank() }) }
                        if (isBegun) finish { isRenaming = true } else PassEnd.FAILED
                    }
                }
            } finally {
                // Also after a walk that stopped half way: some marks have moved.
                if (isRenaming) onRenamed()
            }
        }

    // False when the change could not be saved, and then nothing of it has happened.
    private suspend fun begin(numbers: Map<Int, String>): Boolean {
        val known = settings.state.first().ownNumbers
        if (known + numbers == known) return true
        return settings.update {
            val before = it.ownNumbers.values.toSet()
            it.copy(
                ownNumbers = it.ownNumbers + numbers,
                earlierOwnNumbers = it.earlierOwnNumbers + listOfNotNull(before.takeIf(Set<String>::isNotEmpty)),
                ownNumbersUnfinished = true,
            )
        }
    }

    private suspend fun finish(onWalk: () -> Unit): PassEnd {
        val state = settings.state.first()
        if (!state.ownNumbersUnfinished) return PassEnd.CLEAN
        var end = PassEnd.CLEAN
        if (mayTouchAnything()) {
            onWalk()
            end = walk(changeOf(state, formatter))
        }
        if (end == PassEnd.CLEAN && !settings.update { it.copy(ownNumbersUnfinished = false) }) end = PassEnd.FAILED
        return end
    }

    // Only rows of picture messages and marks on chats hang on the number.
    private suspend fun mayTouchAnything(): Boolean =
        databases.requireDerived { it.dao().rowsAfterId(MessageKind.MMS, 0, 1).isNotEmpty() } ||
            databases.requireUser { user -> user.dao().allChatDecisions().any { it.isMarked } }

    // All picture messages of the store, not the rows: marks count also where derived.db holds no row. The
    // lock is free between two pages.
    private suspend fun walk(change: Change): PassEnd {
        var after = Long.MIN_VALUE
        var end: PassEnd? = null
        while (end == null) {
            coroutineContext.ensureActive()
            when (val stubs = store.stubs(MessageKind.MMS, after, AT_ONCE)) {
                is StoreAnswer.Rows -> {
                    val refs = stubs.value.map { it.ref }
                    end = if (refs.isEmpty()) PassEnd.CLEAN else page(refs, change)
                    after = refs.lastOrNull()?.id ?: after
                }

                else -> {
                    end = endOf(stubs)
                }
            }
        }
        return end
    }

    // T1 on user.db, then T2 on derived.db. Null to go on with the next page. The messages are read before the
    // lock is taken, so that a new one does not wait: a row or note of another message that took an id since
    // then is not one of what was read, and is left alone.
    private suspend fun page(
        refs: List<MessageRef>,
        change: Change,
    ): PassEnd? {
        val read = store.read(refs)
        if (read !is StoreAnswer.Rows) return endOf(read)
        lock.withLock {
            val rows = databases.requireDerived { it.rowsOf(read.value) }
            val renamed =
                databases.requireUser { user ->
                    user.withWriteTransaction {
                        val notes = user.notesAt(refs)
                        val all =
                            read.value.map { message ->
                                val note =
                                    notes[message.ref]?.takeIf {
                                        it.recipe == PRINT_RECIPE && isPrintOf(it.exactPrint, message, change.own)
                                    }
                                // A row of another message at this id says nothing of this one.
                                val row = rows[message.ref]?.takeIf { it.isChatOf(message, change.own) }
                                val country = note?.country ?: countries.ofSim(message.subId)
                                renamed(message, country, change, row?.rowId, row?.chatKey)
                            }
                        moveMarks(user.dao(), all, change)
                        all
                    }
                }
            databases.requireDerived { derived ->
                databases.requireUserThere()
                derived.withWriteTransaction {
                    renamed.forEach { one ->
                        if (one.rowId != null && one.rowKey != one.chatKey) {
                            derived.dao().updateChatKey(one.rowId, one.chatKey)
                        }
                    }
                }
            }
        }
        return null
    }

    private suspend fun moveMarks(
        dao: UserDao,
        messages: List<Renamed>,
        change: Change,
    ) {
        val info = checkNotNull(dao.info()) { "user.db has no information row" }
        val seq = info.lastChange + 1
        var wrote = false
        messages
            .flatMap { one -> (one.formerKeys + listOfNotNull(one.rowKey)).map { it to one.chatKey } }
            .distinct()
            .filter { (from, to) -> from != to }
            .forEach { (from, to) -> if (move(dao, from, to, seq, change)) wrote = true }
        if (wrote) dao.putInfo(info.copy(lastChange = seq))
    }

    // A pin or mute is never dropped. Where the old chat stays, the new one gets a copy, once.
    private suspend fun move(
        dao: UserDao,
        from: String,
        to: String,
        seq: Long,
        change: Change,
    ): Boolean {
        val old = dao.chatDecisions(listOf(from)).singleOrNull()?.takeIf { it.isMarked }
        val new = dao.chatDecisions(listOf(to)).singleOrNull()
        // A later choice to have no mark stands. Marks of both chats are put together where the old one goes;
        // where it stays, the new one keeps its own.
        val isDecided =
            old != null && new != null && if (new.isMarked) !change.onlyAdds else new.changeSeq > old.changeSeq
        val moved = old?.takeUnless { isDecided } ?: return false
        dao.upsertChatDecision(ChatDecisionRow(to, new?.pinnedAt ?: moved.pinnedAt, new?.mutedAt ?: moved.mutedAt, seq))
        if (change.onlyAdds) dao.upsertChatDecision(ChatDecisionRow(from, null, null, seq))
        return true
    }

    private val ChatDecisionRow.isMarked get() = pinnedAt != null || mutedAt != null

    @Suppress("TooGenericExceptionCaught", "SwallowedException") // What was thrown may quote a message.
    private suspend fun guarded(work: suspend () -> PassEnd): PassEnd =
        try {
            work()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            PassEnd.FAILED
        }
}

// The chat key hangs on the parties alone, so a row of that date and those parties follows also while its
// message cannot be read as it was.
private fun MessageRow.isChatOf(
    message: StoredMessage,
    own: OwnNumbers,
) = isPrintOf(exactPrint, message, own) || (dateMs == message.dateMs && partyMark == partyMarkOf(message.parties))

@Suppress("LongParameterList") // What one message is renamed by.
private fun renamed(
    message: StoredMessage,
    country: String?,
    change: Change,
    rowId: Long?,
    rowKey: String?,
) = Renamed(
    message.ref,
    change.formerKeys.mapTo(mutableSetOf()) { it.chatKey(message, country) },
    change.keys.chatKey(message, country),
    rowId,
    rowKey,
)
