// The notes still owed to messages that the person has been told of. One is written at each step, the newest
// first. The worker's.

package com.itoolverse.sabsorted.messaging.alert

/** How often a note that will not take is tried before the message is left to be found again. */
private const val TRIES = 3

internal class Notes(
    private val desk: Desk,
) {
    private class Note(
        val rank: Rank,
    ) {
        val dones = mutableListOf<Pair<AlertEnd, (AlertEnd) -> Unit>>()
        val after = mutableListOf<(isWritten: Boolean) -> Unit>()
        var tries = 0
        var hadOwnAlert = false
    }

    private val owed = LinkedHashMap<String, Note>()

    /** What this process has noted as alerted. */
    private val written = mutableSetOf<String>()

    /** Alerted by its own alert and the note would not take: noted when asked again, not alerted again. */
    private val refused = mutableSetOf<String>()

    val isOwing get() = owed.isNotEmpty()

    /** Told of, and not noted. */
    val owing: Set<String> get() = owed.keys + refused

    fun isWritten(tag: String) = tag in written

    /** Told of, with its note still to be written. */
    fun isOwed(tag: String) = tag in owed

    /**
     * [tag] counts as alerted. [dones] are told [end] once that is noted, or given up. [hadOwnAlert]: should the
     * note not take, it is taken again when asked, rather than alerted once more.
     */
    @Suppress("LongParameterList") // What is owed, and to whom.
    fun owe(
        tag: String,
        rank: Rank,
        dones: List<(AlertEnd) -> Unit> = emptyList(),
        end: AlertEnd = AlertEnd.SHOWING,
        hadOwnAlert: Boolean = true,
        after: (isWritten: Boolean) -> Unit = {},
    ) {
        if (!isMessage(tag) || tag in written) {
            desk.finish(dones, end)
            after(true)
            return
        }
        val note = owed.getOrPut(tag) { Note(rank) }
        dones.forEach { note.dones.add(end to it) }
        note.hadOwnAlert = note.hadOwnAlert || hadOwnAlert
        note.after.add(after)
    }

    /** Takes back a note not yet written, with those waiting for it. */
    fun drop(tag: String): List<(AlertEnd) -> Unit> =
        owed
            .remove(tag)
            ?.dones
            ?.map { it.second }
            .orEmpty()

    /** Notes [tag] as not alerted. False when that could not be written. */
    fun unsee(tag: String): Boolean =
        desk.write(tag, false).also {
            if (it) {
                written.remove(tag)
                refused.remove(tag)
            }
        }

    /** Notes [tag] as alerted now. False when that could not be written. */
    fun see(tag: String): Boolean {
        if (tag in written) return true
        return desk.write(tag, true).also {
            if (it) {
                written.add(tag)
                refused.remove(tag)
            }
        }
    }

    /** Writes one of those owed. False when there is none. */
    @Suppress("ReturnCount") // Each a state in which there is no more to do.
    fun writeOne(): Boolean {
        val (tag, note) = owed.entries.maxByOrNull { it.value.rank } ?: return false
        val isWritten = desk.write(tag, true)
        if (!isWritten && ++note.tries < TRIES) return true
        if (isWritten) {
            written.add(tag)
            refused.remove(tag)
        } else if (note.hadOwnAlert) {
            refused.add(tag)
        }
        owed.remove(tag)
        note.dones.forEach { desk.finish(listOf(it.second), it.first) }
        note.after.forEach { it(isWritten) }
        return true
    }

    fun abandon() {
        owed.values.forEach { note -> desk.finish(note.dones.map { it.second }, AlertEnd.NOT_SHOWING) }
        owed.clear()
    }
}
