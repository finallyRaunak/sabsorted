// One transaction on user.db and how to take it back.

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.user.RemovalDao
import com.itoolverse.sabsorted.data.user.UserDao

/** One thing a decision sets: a field of a note or of a row. [key] names it and is never shown. */
internal interface Slot<V> {
    val key: String

    /** Undo leaves this slot alone once a later act has set any of these. */
    val keys: List<String> get() = listOf(key)

    suspend fun read(dao: UserDao): V

    suspend fun write(
        dao: UserDao,
        value: V,
        seq: Long,
    )

    fun same(
        one: V,
        other: V,
    ) = one == other

    /** What is written over [now] to have [back]; [equalNow] is how many messages are equal, where told. */
    fun onto(
        now: V,
        back: V,
        equalNow: Int?,
    ): V = back

    /** What Undo writes to go from [written] back to [before]. */
    fun restored(
        before: V,
        written: V,
    ): V = before
}

internal class Step<V>(
    val slot: Slot<V>,
    private val before: V,
    private val written: V,
) {
    /** The note that Undo puts back in the bin, whose copies have to be counted first. */
    val binnedAgain: Long? get() = (slot as? NoteSlot<*>)?.noteId?.takeIf { (before as? Bin)?.binAt != null }

    /** The note this step writes to. */
    val noteId: Long? get() = (slot as? NoteSlot<*>)?.noteId ?: (slot as? StandInSlot)?.newId

    suspend fun holds(dao: UserDao) = slot.same(slot.read(dao), written)

    suspend fun revert(
        change: Change,
        equalNow: Int?,
    ) = change.set(slot, slot.onto(slot.read(change.dao), slot.restored(before, written), equalNow))
}

/** A transaction in progress. All it writes takes the number [seq]. */
internal class Change(
    val dao: UserDao,
    val seq: Long,
    /** Of the user.db written. */
    val generationId: String,
    val removals: RemovalDao,
) {
    /** What was set, in groups that Undo takes back whole or not at all. */
    val steps = mutableListOf<List<Step<*>>>()
    val written = mutableSetOf<String>()

    /** Things this act wanted as they already were: an earlier act's Undo leaves them alone. */
    val kept = mutableSetOf<String>()
    private var group: MutableList<Step<*>>? = null

    suspend fun <V> set(
        slot: Slot<V>,
        value: V,
    ) {
        val before = slot.read(dao)
        if (before == value) return
        slot.write(dao, value, seq)
        written += slot.key
        add(Step(slot, before, value))
    }

    /** For a write made already, which Undo takes back by writing [before]. */
    fun <V> did(
        slot: Slot<V>,
        before: V,
        written: V,
    ) {
        this.written += slot.key
        add(Step(slot, before, written))
    }

    private fun add(step: Step<*>) {
        group?.add(step) ?: steps.add(listOf(step))
    }

    /** For a write that Undo leaves as it is. */
    fun wrote(key: String) {
        written += key
    }

    suspend fun together(work: suspend () -> Unit) {
        val together = mutableListOf<Step<*>>()
        group = together
        work()
        group = null
        if (together.isNotEmpty()) steps += together
    }
}

internal class ActUndo(
    /** Of the user.db the act was written to. */
    val generationId: String,
    val seq: Long,
    val steps: List<List<Step<*>>>,
) : Undo {
    @Volatile var broughtWordRuleBack = false

    /** Set by an Undo that found a message of the act gone, and left what was on it. */
    @Volatile var metGone = false
}
