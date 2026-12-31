package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.SendState

private val GONE = listOf(SendState.SENT, SendState.DELIVERED)

/** Marks that no print equals: no draft of ours was there to be cleared, or to hold the copy. */
private const val NO_ROW = "*"
private const val NEVER = "!"

/**
 * The drafts that other apps left in Android's store, and the notes of what was taken from outside. A draft there
 * is changed by nothing here, and is removed only when the person has sent or cleared the copy made of it.
 *
 * A change of our draft is noted before it is made and settled after, by what the draft then holds, so that
 * neither a failed write nor the end of the process leaves a note that says more than happened. Used under the
 * send lock.
 */
@Suppress("TooManyFunctions") // Each is one thing done with these drafts and notes.
internal class StoreDrafts(
    private val store: SendStore,
    private val records: SendRecords,
    private val notes: DraftNotes,
    private val keys: DraftKeys,
) {
    /**
     * The newest draft of [chatKey] to show. [threadIds] are the threads of the chat, for a draft that names no
     * address. None while the notes cannot be read: a sent one could come back.
     */
    suspend fun find(
        chatKey: String,
        threadIds: Set<Long>,
    ): StoreDraft? {
        val done =
            notes.read()?.copies?.filter { it.isCleared || it.clearing != null || it.sentDateMs != null }
                ?: return null
        return all().orEmpty().firstOrNull { draft ->
            done.none { it.isOf(draft) } &&
                draft.body.isNotEmpty() &&
                if (draft.address.isEmpty()) {
                    draft.threadId in threadIds
                } else {
                    orNull { keys.chatKey(draft.address, draft.subId) } == chatKey
                }
        }
    }

    /** Noted before [body], which holds the copy, is saved. False when it could not be: then it is not to be. */
    fun note(
        chatKey: String,
        draft: StoreDraft,
        body: String,
    ): Boolean {
        val chat = notes.hash(chatKey)
        val print = printOf(draft)
        val pending = notes.hash(body)
        if (chat == null || print == null || pending == null) return false
        return notes.change { all ->
            val isNoted = all.copies.any { it.isOf(draft) && it.pending == null && !it.isCleared }
            val entry = Copied(chat, draft.id, draft.dateMs, print, pending = pending)
            if (isNoted) all else all.copy(copies = all.copies.filterNot { it.isOf(draft) } + entry)
        }
    }

    /**
     * Noted before the draft of [chatKey], which holds [old], is deleted because the person emptied it. [shown]
     * is the draft of another app that the box showed. False when it could not be noted.
     */
    suspend fun clearing(
        chatKey: String,
        shown: StoreDraft?,
        old: String?,
    ): Boolean {
        val chat = notes.hash(chatKey)
        val mark = if (old == null) NO_ROW else notes.hash(old)
        val print = shown?.let(::printOf)
        val isHashed = mark != null && (shown == null || print != null)
        val held = chat?.takeIf { isHashed }?.let { held(it) } ?: return false
        return notes.change { all ->
            val marked = all.copies.map { if (it in held) it.copy(clearing = mark) else it }
            val added =
                if (shown != null && all.copies.none { it.isOf(shown) }) {
                    listOf(Copied(chat, shown.id, shown.dateMs, print.orEmpty(), pending = NEVER, clearing = mark))
                } else {
                    emptyList()
                }
            all.copy(copies = marked + added)
        }
    }

    /** The delete that [clearing] announced was not made. */
    fun abandon(chatKey: String) {
        val chat = notes.hash(chatKey)
        notes.change { all ->
            val copies = all.copies.map { if (it.chat == chat) it.copy(clearing = null) else it }
            all.copy(copies = copies.filterNot { it.chat == chat && it.pending == NEVER && it.clearing == null })
        }
    }

    /**
     * Brings the notes of [chatKey] in line with [body], its draft now or null for none. False when that could not
     * be written: then the draft is not to be changed.
     */
    fun settle(
        chatKey: String,
        body: String?,
    ): Boolean {
        // What cannot be read cannot be settled, and is not changed either.
        if (notes.read() == null) return true
        val chat = notes.hash(chatKey)
        val print = body?.let { notes.hash(it) }
        return notes.change { all ->
            Notes(
                all.copies.mapNotNull { if (it.chat == chat) settled(it, print) else it },
                all.handIns.mapNotNull {
                    when {
                        it.chat != chat || it.pending == null -> it
                        it.pending == print -> it.copy(pending = null)
                        else -> null
                    }
                },
            )
        }
    }

    // A draft that is still what was to be deleted was not deleted.
    private fun settled(
        entry: Copied,
        print: String?,
    ): Copied? {
        val isDeleted = entry.clearing != null && entry.clearing != print
        val kept = entry.copy(clearing = null)
        return when {
            isDeleted -> kept.copy(isCleared = true, pending = null)
            kept.pending == null -> kept
            kept.pending == print -> kept.copy(pending = null)
            else -> null
        }
    }

    /** The draft of [chatKey] goes into a message dated [dateMs]. False when that could not be noted. */
    suspend fun sentIn(
        chatKey: String,
        dateMs: Long,
    ): Boolean {
        val held = notes.hash(chatKey)?.let { held(it) } ?: return false
        return notes.change { all ->
            all.copy(copies = all.copies.map { if (it in held) it.copy(sentDateMs = dateMs) else it })
        }
    }

    /** Removes the drafts whose copy was cleared, or has been sent. One that stays is tried again next time. */
    suspend fun removeDone() {
        val done =
            notes
                .read()
                ?.copies
                ?.filter { it.isCleared || isSent(it) }
                .orEmpty()
        val drafts = if (done.isEmpty()) null else all()
        if (drafts == null) return
        val gone = done.filter { entry -> drafts.firstOrNull { entry.isOf(it) }?.let(::remove) != false }
        notes.change { it.copy(copies = it.copies - gone.toSet()) }
    }

    /** Before the draft of [from] moves to [to], where [body] will hold it: its notes are written for [to]. */
    suspend fun adopt(
        from: String,
        to: String,
        body: String,
    ): Boolean {
        val old = notes.hash(from)
        val new = notes.hash(to)
        val pending = notes.hash(body)
        val held = old?.takeIf { new != null && pending != null }?.let { held(it) } ?: return false
        val moving = held.map { it.copy(chat = new.orEmpty(), pending = pending) }
        return notes.change { all ->
            val replaced = all.copies.filterNot { it.chat == new && moving.any { m -> m.print == it.print } }
            all.copy(copies = replaced + moving)
        }
    }

    /** After the move: what was held under [chatKey] is held under its new key. */
    suspend fun forget(chatKey: String) {
        val held = notes.hash(chatKey)?.let { held(it) } ?: return
        notes.change { it.copy(copies = it.copies - held) }
    }

    /** Null when that cannot be told. */
    fun isHandedIn(id: String): Boolean? {
        val hash = notes.hash(id)
        val all = notes.read()
        return if (hash == null || all == null) null else all.handIns.any { it.id == hash && it.pending == null }
    }

    /** Noted before [body], which holds the text handed in, is saved. */
    fun noteHandIn(
        chatKey: String,
        id: String,
        body: String,
    ): Boolean {
        val hash = notes.hash(id)
        val chat = notes.hash(chatKey)
        val pending = notes.hash(body)
        if (hash == null || chat == null || pending == null) return false
        return notes.change { all ->
            all.copy(handIns = all.handIns.filterNot { it.id == hash } + HandedIn(hash, chat, pending))
        }
    }

    /** The notes of [chat] whose text is still in the draft: not sent, or given back since. */
    private suspend fun held(chat: String): Set<Copied>? =
        notes
            .read()
            ?.copies
            ?.filter { it.chat == chat && !it.isCleared }
            ?.filter { entry -> statesOf(entry)?.all { it == SendState.DRAFT } != false }
            ?.toSet()

    /** Null when the text was never sent; an empty list when it was given back. What cannot be read may be out. */
    private suspend fun statesOf(entry: Copied): List<SendState>? {
        val date = entry.sentDateMs ?: return null
        val sends = records.read { it.sendsDated(date) }
        return sends?.filter { notes.hash(it.chatKey) == entry.chat }?.map { it.state } ?: listOf(SendState.UNKNOWN)
    }

    private suspend fun isSent(entry: Copied): Boolean {
        val states = statesOf(entry)
        return !states.isNullOrEmpty() && states.all { it in GONE }
    }

    private fun printOf(draft: StoreDraft) = notes.hash("${draft.address}\u0000${draft.body}")

    private fun Copied.isOf(draft: StoreDraft) =
        storeId == draft.id && dateMs == draft.dateMs && print == printOf(draft)

    private fun remove(draft: StoreDraft): Boolean {
        val sms = OutgoingSms(draft.address, draft.body, draft.dateMs, draft.subId)
        return (store.deleteDraft(smsRef(draft.id), sms) as? StoreAnswer.Rows)?.value == true
    }

    private fun all(): List<StoreDraft>? = (store.drafts() as? StoreAnswer.Rows)?.value
}
