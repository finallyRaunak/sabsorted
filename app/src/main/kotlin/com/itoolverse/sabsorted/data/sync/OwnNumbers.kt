// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.requireDerived
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.db.requireUserThere
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDao
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext

/** Picture messages read and rewritten at a time; reading one hashes its parts. */
private const val AT_ONCE = 100

/** This phone's numbers by SIM, as the phone tells them now. Null when it cannot. */
fun interface OwnNumberSource {
    suspend fun current(): Map<Int, String>?
}

/**
 * This phone's own number is left out of the chat key and the exact print of a picture message. When a number
 * becomes known or changes, both are made anew in the notes and rows, and pins and group mutes move to the new
 * chat key. The numbers are saved as known only after all of it, so that after a death it is all done again;
 * what is done already is not written twice.
 *
 * A number that the phone does not tell stays known. SMS are not touched: nothing of theirs hangs on it.
 */
@Suppress("LongParameterList") // What it reads, writes and asks.
class OwnNumberChange(
    private val source: OwnNumberSource,
    private val settings: PhoneStateRepository,
    private val store: MessageStore,
    private val databases: DatabaseAccess,
    private val lock: WriterLock,
    private val catchUp: CatchUp,
    private val countries: Countries,
    private val formatter: NumberFormatter,
) {
    private class Change(
        val old: OwnNumbers,
        val new: OwnNumbers,
        /** Whether all that was own still is: then no chat keeps its old key, and its marks move. */
        val onlyAdds: Boolean,
    )

    /** For what the phone tells. A source that fails changes nothing, and nothing waits for it. */
    suspend fun run(): PassEnd {
        var told: Map<Int, String>? = null
        guarded {
            told = source.current()
            PassEnd.CLEAN
        }
        return told?.let { apply(it) } ?: PassEnd.CLEAN
    }

    /** [numbers] by SIM, also as the person typed them. Those of other SIMs stay. */
    suspend fun apply(numbers: Map<Int, String>): PassEnd =
        guarded {
            lock.withLock { changeTo(numbers.filterValues { it.isNotBlank() }) }
        }

    private suspend fun changeTo(numbers: Map<Int, String>): PassEnd {
        val known = settings.state.first().ownNumbers
        val next = known + numbers
        if (next == known) return PassEnd.CLEAN
        val new = OwnNumbers(next.values)
        val change = Change(OwnNumbers(known.values), new, known.values.all(new::isOwn))
        var end = rewrite(change)
        if (end == PassEnd.CLEAN && !settings.update { it.copy(ownNumbers = next) }) end = PassEnd.FAILED
        // Once more: a decision made meanwhile was noted by the numbers known then.
        return if (end == PassEnd.CLEAN) rewrite(change) else end
    }

    // All picture messages of the store, not the rows: notes count also where derived.db holds no row.
    private suspend fun rewrite(change: Change): PassEnd {
        var after = Long.MIN_VALUE
        var end: PassEnd? = null
        while (end == null) {
            coroutineContext.ensureActive()
            when (val stubs = store.stubs(MessageKind.MMS, after, AT_ONCE)) {
                is StoreAnswer.Rows -> {
                    val refs = stubs.value.map { it.ref }
                    end = if (refs.isEmpty()) PassEnd.CLEAN else rewrite(refs, change)
                    after = refs.lastOrNull()?.id ?: after
                }

                else -> {
                    end = endOf(stubs)
                }
            }
        }
        return end
    }

    // Null to go on with the next page.
    private suspend fun rewrite(
        refs: List<MessageRef>,
        change: Change,
    ): PassEnd? {
        val read = store.read(refs)
        if (read !is StoreAnswer.Rows) return endOf(read)
        page(read.value, change)
        return PassEnd.FAILED.takeUnless { catchUp.runLocked() }
    }

    /** What one message has, and is to have. */
    private class Renamed(
        val message: StoredMessage,
        val exactPrint: String,
        val oldChatKey: String,
        val chatKey: String,
        val note: MessageDecisionRow?,
    )

    // T1 on user.db, then T2 on derived.db.
    private suspend fun page(
        messages: List<StoredMessage>,
        change: Change,
    ) {
        val rows = databases.requireDerived { it.rowsOf(messages) }

        fun isThis(
            print: String,
            message: StoredMessage,
        ) = isPrintOf(print, message, change.old) || isPrintOf(print, message, change.new)
        val renamed =
            databases.requireUser { user ->
                user.withWriteTransaction {
                    val notes = user.notesAt(messages.map { it.ref })
                    val all =
                        messages.map { message ->
                            val note =
                                notes[message.ref]?.takeIf {
                                    it.recipe == PRINT_RECIPE && isThis(it.exactPrint, message)
                                }
                            renamed(message, note, change)
                        }
                    write(user.dao(), all, rows.mapValues { it.value.exactPrint to it.value.chatKey }, change)
                    all
                }
            }
        databases.requireDerived { derived ->
            databases.requireUserThere()
            derived.withWriteTransaction {
                renamed.forEach { one ->
                    val row = rows[one.message.ref]
                    // A row of another message at this id is left to the light pass.
                    if (row != null && isThis(row.exactPrint, one.message)) {
                        if (row.exactPrint != one.exactPrint || row.chatKey != one.chatKey) {
                            derived.dao().updateIdentity(row.rowId, one.exactPrint, one.chatKey)
                        }
                    }
                }
            }
        }
    }

    private suspend fun renamed(
        message: StoredMessage,
        note: MessageDecisionRow?,
        change: Change,
    ): Renamed {
        val country = note?.country ?: countries.ofSim(message.subId)
        return Renamed(
            message,
            exactPrintOf(message, change.new),
            KeyMaker(formatter, change.old).chatKey(message, country),
            KeyMaker(formatter, change.new).chatKey(message, country),
            note,
        )
    }

    private suspend fun write(
        dao: UserDao,
        messages: List<Renamed>,
        rows: Map<MessageRef, Pair<String, String>>,
        change: Change,
    ) {
        val info = checkNotNull(dao.info()) { "user.db has no information row" }
        val seq = info.lastChange + 1
        var wrote = false
        messages.forEach { one ->
            val note = one.note ?: return@forEach
            // Also a note that is done while its row is not: the catch-up then places that row by it.
            val rowPrint = rows[one.message.ref]?.first
            val rowBehind = rowPrint != null && rowPrint != one.exactPrint
            if (note.exactPrint != one.exactPrint || rowBehind) {
                dao.updateNote(note.copy(exactPrint = one.exactPrint, changeSeq = seq))
                wrote = true
            }
        }
        val moves =
            messages
                .filter { it.oldChatKey != it.chatKey }
                .flatMap { one ->
                    listOfNotNull(one.oldChatKey, rows[one.message.ref]?.second).map { it to one.chatKey }
                }.distinct()
                .filter { (from, to) -> from != to }
        moves.forEach { (from, to) -> if (move(dao, from, to, seq, change)) wrote = true }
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
        // Not over a mark that is there, nor over a later choice to have none.
        val isDecided = old != null && new != null && (new.isMarked || new.changeSeq > old.changeSeq)
        val moved = old?.takeIf { change.onlyAdds || !isDecided } ?: return false
        val pinnedAt = new?.pinnedAt ?: moved.pinnedAt
        val mutedAt = new?.mutedAt ?: moved.mutedAt
        dao.upsertChatDecision(ChatDecisionRow(to, pinnedAt, mutedAt, seq))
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
