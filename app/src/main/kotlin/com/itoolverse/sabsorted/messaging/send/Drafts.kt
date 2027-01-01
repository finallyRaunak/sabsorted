package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [FULL] where no more files are taken. */
internal enum class Attached { SAVED, FULL, NOT_SAVED }

/**
 * The drafts, one for each chat. Ours is the main copy: in user.db, so that it needs neither the SMS role nor
 * Android's store.
 *
 * A save of the box can arrive late, after a later one or after its text was sent, and the box may not show yet
 * what was put into its draft from elsewhere. So each save carries the mark taken when the box was read, and
 * what it had seen. What a screen has to do is written beside [BoxText].
 */
@Suppress("TooManyFunctions") // Each is one thing done with a draft.
class Drafts internal constructor(
    private val databases: DatabaseAccess,
    private val records: SendRecords,
    private val store: StoreDrafts,
    private val moves: DraftMoves,
    private val lock: SendLock,
    private val clock: () -> Long,
) {
    /** Our draft as read. While not [isSettled] the notes beside it cannot be written, and it is left as it is. */
    private class Own(
        val row: DraftRow?,
        val isSettled: Boolean,
    )

    /** A send, or a box that emptied the draft: then [by] is what that box had seen. */
    private class End(
        val mark: Long,
        val by: Long?,
    )

    private val numbers = BoxNumbers()

    // All three are read and changed under the send lock alone.
    // What last ended the draft of a chat.
    private val ended = HashMap<String, End>()
    private val saved = HashMap<String, Long>()
    private val unshown = Unshown()

    /** Take it when the text is read from the box, and give it to [save] with that text. */
    fun boxRead(): Long = numbers.next()

    /**
     * For a chat that is opened, before its box saves anything. [threadIds] are its threads in Android's store.
     * Null when there is no draft. Throws [DatabaseUnavailable] when ours cannot be read, so that no box takes
     * that for none and writes over it.
     */
    suspend fun open(
        chatKey: String,
        threadIds: Set<Long> = emptySet(),
    ): ShownDraft? =
        lock.locked {
            val gathered = gather(chatKey)
            val own = own(chatKey)
            // With no draft under this key, one that is or may be under an old key is not an empty box.
            if (own == null || (own.row == null && gathered?.isLeft != false)) throw DatabaseUnavailable()
            store.removeDone()
            own.row?.let { shown(it) } ?: foreign(chatKey, threadIds)
        }

    /** Our draft of [chatKey] now and after each change of it. */
    fun observe(chatKey: String): Flow<ShownDraft?> =
        databases
            .observeUser { it.sends().draftChanges(chatKey) }
            // Read again under the lock, so that what it says it has seen is what it holds.
            .map { lock.locked { own(chatKey)?.row?.let { shown(it) } } }

    suspend fun save(
        box: BoxText,
        version: Long,
    ): SaveResult =
        lock.locked {
            val chatKey = box.chatKey
            val end = ended[chatKey]
            // The box that emptied the draft has not taken the answer yet: what it holds is newer than that.
            val isOwnClear = end != null && box.seen == end.by
            val isEnded = end != null && !isOwnClear && box.seen != 0L && box.seen < end.mark
            // Restored from before the process ended: it may hold what was sent, or lack what was added.
            val isOld = isEnded || numbers.isForeign(box.seen)
            when {
                version < (saved[chatKey] ?: 0) -> {
                    answer(SaveEnd.OVERTAKEN, own(chatKey)?.row?.let { shown(it) })
                }

                isOld -> {
                    outdated(chatKey)
                }

                else -> {
                    saved[chatKey] = version
                    // What it showed of another app went with its own clear.
                    write(if (isOwnClear) box.withoutStore() else box)
                }
            }
        }

    /**
     * Text another app gave for this chat: it goes after what is kept, and sends nothing. [handIn] names this one
     * hand-over, so that the same one arriving again, also after a restart, is not added twice. False when not
     * saved.
     */
    suspend fun appendFromOutside(
        chatKey: String,
        recipients: List<String>,
        body: String,
        handIn: String,
    ): Boolean =
        lock.locked {
            gather(chatKey)
            val own = own(chatKey)?.takeIf { it.isSettled }
            val isTaken = if (own == null) null else store.isHandedIn(handIn)
            when {
                body.isEmpty() -> true
                own == null || isTaken == null -> false
                else -> isTaken || append(chatKey, recipients, body, handIn, own.row)
            }
        }

    /** True only where it is known that the draft of [chatKey] took the hand-over named [handIn]. */
    suspend fun hasTaken(
        chatKey: String,
        handIn: String,
    ): Boolean =
        lock.locked {
            gather(chatKey)
            own(chatKey)?.isSettled == true && store.isHandedIn(handIn) == true
        }

    /**
     * Whether the draft of [chatKey] holds what a box which has [seen] does not show, or not a file that it does.
     * Under the lock.
     */
    internal fun isNewerThan(
        chatKey: String,
        seen: Long,
    ) = numbers.isForeign(seen) || unshown.isNewerThan(chatKey, seen) || numbers.isRefiledSince(chatKey, seen)

    /** A file of the draft of [chatKey] was added or taken away. Under the lock. */
    internal fun refiled(chatKey: String) = numbers.refiled(chatKey)

    /**
     * Saves the draft of [chatKey] with the files that [add] makes of its own. With none of ours, the draft of
     * another app, which the box shows, is taken into it first. Under the lock.
     */
    @Suppress("ReturnCount") // Each thing that keeps the file out.
    internal suspend fun attach(
        chatKey: String,
        recipients: List<String>,
        threadIds: Set<Long>,
        add: (String?) -> String?,
    ): Attached {
        val gathered = gather(chatKey)
        val own = own(chatKey)
        if (own == null || (own.row == null && gathered?.isLeft != false)) return Attached.NOT_SAVED
        val old = own.row
        val files = add(old?.attachmentFiles) ?: return Attached.FULL
        // Not "none there" while theirs cannot be read: it would go from the box, and the file without its text.
        val theirs = (if (old == null) store.seek(chatKey, threadIds) else Sought(null)) ?: return Attached.NOT_SAVED
        val from = theirs.draft
        if (from != null && !store.note(chatKey, from, from.body)) return Attached.NOT_SAVED
        val to = old?.recipients?.takeIf { it.isNotEmpty() } ?: lines(recipients)
        val body = old?.body ?: from?.body.orEmpty()
        val row = DraftRow(chatKey, to, body, files, old?.simSlot, clock())
        if (records.change { it.putDraft(row) } == null) return Attached.NOT_SAVED
        if (from != null) {
            store.settle(chatKey, body)
            unshown.add(chatKey, boxRead(), body, isBefore = true, from = from)
        }
        refiled(chatKey)
        return Attached.SAVED
    }

    /** Before the draft of [chatKey] goes into a message dated [dateMs]. Under the lock. */
    internal suspend fun sending(
        chatKey: String,
        dateMs: Long,
    ): Boolean {
        own(chatKey)
        return store.sentIn(chatKey, dateMs)
    }

    /**
     * Whether text may be put back into the draft of [chatKey]: a note of it that cannot be settled would be lost
     * by that. Under the lock.
     */
    internal suspend fun canPutBack(chatKey: String): Boolean = own(chatKey)?.isSettled == true

    /**
     * The text of [chatKey] went into a send that was tapped at [tapMark]: what was read from the box before the
     * tap is in it, and so is everything given back until now. Under the lock.
     */
    internal fun taken(
        chatKey: String,
        tapMark: Long,
    ) {
        saved[chatKey] = maxOf(tapMark, saved[chatKey] ?: 0)
        ended[chatKey] = End(tapMark, by = null)
        unshown.remove(chatKey)
    }

    /** Puts the text of [sends], one message, before what the box holds now. Call inside a transaction. */
    internal suspend fun putBack(
        dao: SendDao,
        sends: List<SendRow>,
    ) {
        val first = sends.first()
        val newer = dao.draft(first.chatKey)
        dao.putDraft(
            DraftRow(
                chatKey = first.chatKey,
                recipients = newer?.recipients ?: lines(sends.map { it.recipient }),
                body = joined(first.body.orEmpty(), newer?.body.orEmpty()),
                attachmentFiles =
                    listOfNotNull(first.attachmentFiles, newer?.attachmentFiles).joinToString("\n").ifEmpty { null },
                simSlot = newer?.simSlot ?: first.simSlot,
                updatedAt = clock(),
            ),
        )
    }

    /** After the transaction of [putBack] has committed. Under the lock. */
    internal fun gaveBack(
        chatKey: String,
        text: String,
    ) = unshown.add(chatKey, boxRead(), text, isBefore = true)

    internal suspend fun removeSent() = lock.locked { store.removeDone() }

    // What moves here is new to a box of this chat, and takes with it what was added under the old key.
    private suspend fun gather(chatKey: String): Gathered? =
        moves.gather(chatKey)?.also { gathered ->
            gathered.moved.forEach {
                // Gone with the draft: a box still on the old key would write it there a second time.
                unshown.remove(it.from)
                unshown.add(chatKey, boxRead(), it.text, isBefore = !it.isAfter)
            }
        }

    // Null when the database cannot be read, which is not the same as no draft.
    private suspend fun own(chatKey: String): Own? {
        val read = records.read { Own(it.draft(chatKey), isSettled = false) } ?: return null
        return Own(read.row, store.settle(chatKey, read.row?.body))
    }

    // Not "no draft" while ours cannot be read: the box would write its old text over it.
    private suspend fun outdated(chatKey: String): SaveResult {
        val own = own(chatKey) ?: return notSaved()
        return answer(SaveEnd.OUTDATED, own.row?.let { shown(it) })
    }

    private fun shown(row: DraftRow) =
        ShownDraft(recipientsOf(row.recipients), row.body, row.attachmentFiles, boxRead())

    private fun recipientsOf(lines: String) = lines.split('\n').filter { it.isNotEmpty() }

    private suspend fun foreign(
        chatKey: String,
        threadIds: Set<Long>,
    ) = store.find(chatKey, threadIds)?.let {
        ShownDraft(listOf(it.address).filter(String::isNotEmpty), it.body, null, boxRead(), it)
    }

    private suspend fun write(box: BoxText): SaveResult {
        // A draft that no copy of another app is in saves whether or not its notes can be written.
        val own = own(box.chatKey)?.takeIf { it.isSettled || !store.holdsCopy(box.chatKey) } ?: return notSaved()
        val body = unshown.addedTo(box)
        val from = box.fromStore
        val isAsShown = body == from?.body
        val isUntouched = isAsShown && own.row == null && !box.isForSend
        return when {
            // Shown and not touched: it stays where it is, and is not copied.
            isUntouched -> answer(SaveEnd.SAVED, ShownDraft(box.recipients, body, null, boxRead(), from))

            body.isEmpty() -> clear(box, own.row)

            from != null && !store.note(box.chatKey, from, body) -> notSaved()

            else -> put(box, body, own.row)
        }
    }

    // The files stay as they are: they are added and removed by what attaches, sends and gives back.
    private suspend fun put(
        box: BoxText,
        body: String,
        old: DraftRow?,
    ): SaveResult {
        val row = rowOf(box, body, old)
        if (records.change { it.putDraft(row) } == null) return notSaved()
        store.settle(box.chatKey, body)
        return answer(SaveEnd.SAVED, shown(row))
    }

    private fun rowOf(
        box: BoxText,
        body: String,
        old: DraftRow?,
    ): DraftRow {
        val to = if (box.recipients.isEmpty()) old?.recipients.orEmpty() else lines(box.recipients)
        return DraftRow(box.chatKey, to, body, old?.attachmentFiles, old?.simSlot, clock())
    }

    // Only a box that showed a text clears one. With files, the draft stays without its text.
    private suspend fun clear(
        box: BoxText,
        old: DraftRow?,
    ): SaveResult {
        val wasShown = !old?.body.isNullOrEmpty() || box.fromStore != null
        val left = old?.takeIf { it.attachmentFiles != null }?.let { rowOf(box, "", it) }
        val isCleared =
            (!wasShown || store.clearing(box.chatKey, box.fromStore, old?.body)) &&
                when {
                    left != null -> records.change { it.putDraft(left) } != null
                    old != null -> records.change { it.deleteDraft(box.chatKey) } != null
                    else -> true
                }
        if (!isCleared) return notSaved()
        if (wasShown) {
            store.settle(box.chatKey, left?.body)
            store.removeDone()
            ended[box.chatKey] = End(boxRead(), by = box.seen)
        }
        // What this box was not shown of the files stays untold to others.
        if (left != null && unshown.isNewerThan(box.chatKey, box.seen)) refiled(box.chatKey)
        // What was added to it went with it, and is not to be added again.
        unshown.remove(box.chatKey)
        return answer(SaveEnd.SAVED, left?.let { shown(it) })
    }

    private fun notSaved() = answer(SaveEnd.NOT_SAVED, null)

    private fun answer(
        end: SaveEnd,
        draft: ShownDraft?,
    ) = SaveResult(end, draft, draft?.seen ?: boxRead())

    @Suppress("LongParameterList") // One value for each thing handed in.
    private suspend fun append(
        chatKey: String,
        recipients: List<String>,
        body: String,
        handIn: String,
        old: DraftRow?,
    ): Boolean {
        // With no draft of ours, the one of another app is the kept one.
        val from = if (old == null) store.find(chatKey, emptySet()) else null
        val text = joined(old?.body ?: from?.body.orEmpty(), body)
        val isNoted =
            (from == null || store.note(chatKey, from, text)) && store.noteHandIn(chatKey, handIn, text)
        if (!isNoted) return false
        val to = old?.recipients?.takeIf { it.isNotEmpty() } ?: lines(recipients)
        val row = DraftRow(chatKey, to, text, old?.attachmentFiles, old?.simSlot, clock())
        val isWritten = records.change { it.putDraft(row) } != null
        if (isWritten) {
            store.settle(chatKey, text)
            val number = boxRead()
            if (from != null) unshown.add(chatKey, number, from.body, isBefore = true, from = from)
            unshown.add(chatKey, number, body, isBefore = false)
        }
        return isWritten
    }

    private fun lines(recipients: List<String>) = recipients.joinToString("\n")
}
