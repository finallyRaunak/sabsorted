package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendDao
import com.itoolverse.sabsorted.data.user.SendRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.atomic.AtomicLong

/**
 * The draft of a chat as the box is to show it. Keep [seen] and [fromStore] with the box and give them back with
 * each save. A box that shows a draft takes a later one when its [seen] is greater.
 */
class ShownDraft(
    val recipients: List<String>,
    val body: String,
    val files: String?,
    val seen: Long,
    /** Set where this is the draft another app left in Android's store, which is not ours yet. */
    val fromStore: StoreDraft? = null,
) {
    override fun toString() = "ShownDraft(content hidden)"
}

/** What the box holds. Empty [recipients] leave those of the draft. */
@Suppress("LongParameterList") // One value for each thing the box knows.
class BoxText(
    val chatKey: String,
    val recipients: List<String>,
    val body: String,
    val files: String? = null,
    val seen: Long = 0,
    val fromStore: StoreDraft? = null,
    /** The save before a send: a shown draft of another app is then copied also when it was not edited. */
    val isForSend: Boolean = false,
) {
    override fun toString() = "BoxText(content hidden)"
}

/** [OVERTAKEN]: the box was saved or sent since this was read, so nothing is to be said. */
enum class SaveEnd { SAVED, OVERTAKEN, NOT_SAVED }

/**
 * The drafts, one for each chat. Ours is the main copy: in user.db, so that it needs neither the SMS role nor
 * Android's store.
 *
 * A save of the box can arrive late, after a later one or after its text was sent, and the box may not show yet
 * what was put into its draft from elsewhere. So each save carries the mark taken when the box was read, and
 * what it had seen.
 */
@Suppress("TooManyFunctions") // Each is one thing done with a draft.
class Drafts internal constructor(
    private val databases: DatabaseAccess,
    private val records: SendRecords,
    private val store: StoreDrafts,
    private val lock: SendLock,
    private val clock: () -> Long,
) {
    /** Text that the box did not put into its draft itself, given back or from outside. */
    private class Change(
        val number: Long,
        val text: String,
        val isBefore: Boolean,
        val storeId: Long? = null,
    )

    private class Own(
        val row: DraftRow?,
    )

    private val order = AtomicLong()

    // All three are read and changed under the send lock alone.
    private val taken = HashMap<String, Long>()
    private val saved = HashMap<String, Long>()
    private val changes = HashMap<String, MutableList<Change>>()

    /** Take it when the text is read from the box, and give it to [save] with that text. */
    fun boxRead(): Long = order.incrementAndGet()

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
            store.removeDone()
            val own = own(chatKey) ?: throw DatabaseUnavailable()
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
    ): SaveEnd =
        lock.locked {
            val chatKey = box.chatKey
            if (version < maxOf(taken[chatKey] ?: 0, saved[chatKey] ?: 0)) {
                SaveEnd.OVERTAKEN
            } else {
                saved[chatKey] = version
                write(box)
            }
        }

    /** Text another app gave for this chat: it goes after what is kept, and sends nothing. False when not saved. */
    suspend fun appendFromOutside(
        chatKey: String,
        recipients: List<String>,
        body: String,
    ): Boolean =
        lock.locked {
            val own = own(chatKey)
            when {
                body.isEmpty() -> true
                own == null -> false
                else -> append(chatKey, recipients, body, own.row)
            }
        }

    /** Whether the draft of [chatKey] holds text that a box which has [seen] does not show. Under the lock. */
    internal fun isNewerThan(
        chatKey: String,
        seen: Long,
    ) = latest(chatKey) > seen

    /** Before the draft of [chatKey] goes into a message dated [dateMs]. Under the lock. */
    internal suspend fun sending(
        chatKey: String,
        dateMs: Long,
    ): Boolean {
        own(chatKey)
        return store.sentIn(chatKey, dateMs)
    }

    /**
     * The text of [chatKey] went into a send that was tapped at [tapMark]: what was read from the box before the
     * tap is in it, and so is everything given back until now. Under the lock.
     */
    internal fun taken(
        chatKey: String,
        tapMark: Long,
    ) {
        taken[chatKey] = maxOf(tapMark, taken[chatKey] ?: 0)
        changes.remove(chatKey)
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
                attachmentFiles = newer?.attachmentFiles,
                simSlot = newer?.simSlot ?: first.simSlot,
                updatedAt = clock(),
            ),
        )
    }

    /** After the transaction of [putBack] has committed. Under the lock. */
    internal fun gaveBack(
        chatKey: String,
        text: String,
    ) = changed(chatKey, Change(boxRead(), text, isBefore = true))

    internal suspend fun removeSent() = lock.locked { store.removeDone() }

    private fun changed(
        chatKey: String,
        change: Change,
    ) {
        changes.getOrPut(chatKey) { mutableListOf() } += change
    }

    private fun latest(chatKey: String) = changes[chatKey]?.last()?.number ?: 0

    // Null when the database cannot be read, which is not the same as no draft.
    private suspend fun own(chatKey: String): Own? =
        records.read { Own(it.draft(chatKey)) }?.also { store.confirm(chatKey, it.row?.body) }

    private fun shown(row: DraftRow) =
        ShownDraft(
            row.recipients.split('\n').filter { it.isNotEmpty() },
            row.body,
            row.attachmentFiles,
            latest(row.chatKey),
        )

    private suspend fun foreign(
        chatKey: String,
        threadIds: Set<Long>,
    ) = store.find(chatKey, threadIds)?.let {
        ShownDraft(listOf(it.address).filter(String::isNotEmpty), it.body, null, latest(chatKey), it)
    }

    private suspend fun write(box: BoxText): SaveEnd {
        val own = own(box.chatKey) ?: return SaveEnd.NOT_SAVED
        // What the box has not shown is added again, or it would be written over.
        val body =
            changes[box.chatKey]
                .orEmpty()
                .filter { it.number > box.seen && (it.storeId == null || it.storeId != box.fromStore?.id) }
                .fold(box.body) { text, change ->
                    if (change.isBefore) joined(change.text, text) else joined(text, change.text)
                }
        val from = box.fromStore?.takeUnless(store::isCopied)
        val isAsShown = body == from?.body && box.files == null
        val isUntouched = isAsShown && own.row == null && !box.isForSend
        return when {
            // Shown and not touched: it stays where it is, and is not copied.
            from != null && isUntouched -> SaveEnd.SAVED

            from != null && !store.note(box.chatKey, from, body) -> SaveEnd.NOT_SAVED

            else -> put(box, body, own.row)
        }
    }

    private suspend fun put(
        box: BoxText,
        body: String,
        old: DraftRow?,
    ): SaveEnd {
        val isEmpty = body.isEmpty() && box.files == null
        val isWritten =
            records.change { dao ->
                if (isEmpty) {
                    dao.deleteDraft(box.chatKey)
                } else {
                    val to = if (box.recipients.isEmpty()) old?.recipients.orEmpty() else lines(box.recipients)
                    dao.putDraft(DraftRow(box.chatKey, to, body, box.files, old?.simSlot, clock()))
                }
            } != null
        if (isWritten) store.confirm(box.chatKey, body)
        val wasShown = old != null || box.fromStore != null
        if (isWritten && isEmpty && wasShown) store.cleared(box.chatKey)
        return if (isWritten) SaveEnd.SAVED else SaveEnd.NOT_SAVED
    }

    private suspend fun append(
        chatKey: String,
        recipients: List<String>,
        body: String,
        old: DraftRow?,
    ): Boolean {
        // With no draft of ours, the one of another app is the kept one.
        val from = if (old == null) store.find(chatKey, emptySet()) else null
        val text = joined(old?.body ?: from?.body.orEmpty(), body)
        if (from != null && !store.note(chatKey, from, text)) return false
        val to = old?.recipients?.takeIf { it.isNotEmpty() } ?: lines(recipients)
        val row = DraftRow(chatKey, to, text, old?.attachmentFiles, old?.simSlot, clock())
        val isWritten = records.change { it.putDraft(row) } != null
        if (isWritten) {
            store.confirm(chatKey, text)
            val number = boxRead()
            if (from != null) changed(chatKey, Change(number, from.body, isBefore = true, storeId = from.id))
            changed(chatKey, Change(number, body, isBefore = false))
        }
        return isWritten
    }

    private fun lines(recipients: List<String>) = recipients.joinToString("\n")

    private fun joined(
        first: String,
        then: String,
    ) = when {
        first.isEmpty() -> then
        then.isEmpty() -> first
        else -> "$first\n$then"
    }
}
