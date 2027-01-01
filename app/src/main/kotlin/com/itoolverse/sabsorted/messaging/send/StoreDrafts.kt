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

/** [draft] is null where there is none. */
internal class Sought(
    val draft: StoreDraft?,
)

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
    ): StoreDraft? = seek(chatKey, threadIds)?.draft

    /**
     * As [find], but null where the notes or the drafts cannot be read, which is not the same as none. Without
     * the role no draft of another app can be read, and none is told.
     */
    suspend fun seek(
        chatKey: String,
        threadIds: Set<Long>,
    ): Sought? {
        val done = notes.read()?.copies?.filter { it.isCleared || it.clearing != null || it.sentDateMs != null }
        val answer = if (done == null) StoreAnswer.Failed else store.drafts()
        if (done == null || answer == StoreAnswer.Failed) return null
        val drafts = (answer as? StoreAnswer.Rows)?.value.orEmpty()
        return Sought(
            drafts.firstOrNull { draft ->
                done.none { it.isOf(draft) } &&
                    draft.body.isNotEmpty() &&
                    if (draft.address.isEmpty()) {
                        draft.threadId in threadIds
                    } else {
                        orNull { keys.chatKey(draft.address, draft.subId) } == chatKey
                    }
            },
        )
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
        // Where it cannot be told whether the chat has a copy, it is cleared as any other.
        val chat = notes.hash(chatKey)
        val held = chat?.let { held(it) } ?: return true
        val mark = old?.let(notes::hash) ?: NO_ROW
        val print = shown?.let(::printOf).orEmpty()
        return notes.change { all ->
            val marked = all.copies.map { if (it in held) it.copy(clearing = mark) else it }
            val added =
                if (shown != null && all.copies.none { it.isOf(shown) }) {
                    listOf(Copied(chat, shown.id, shown.dateMs, print, pending = NEVER, clearing = mark))
                } else {
                    emptyList()
                }
            all.copy(copies = marked + added)
        }
    }

    /** Whether a draft of another app is noted as copied into the draft of [chatKey]. */
    fun holdsCopy(chatKey: String): Boolean {
        val chat = notes.hash(chatKey)
        return notes.read()?.copies?.any { it.chat == chat } == true
    }

    /**
     * Brings the notes of [chatKey] in line with [body], its draft now or null for none; a draft of files with no
     * text holds none. False when that could not be read or written: then a draft that holds a copy is not to be
     * changed, and no text is appended or put back.
     */
    fun settle(
        chatKey: String,
        body: String?,
    ): Boolean {
        val chat = notes.hash(chatKey)
        val print = body?.takeIf { it.isNotEmpty() }?.let(notes::hash)
        return notes.change { all ->
            Notes(
                all.copies.mapNotNull { if (it.chat == chat) settled(it, print) else it },
                all.handIns.map { if (it.chat == chat && it.pending == print) it.copy(pending = null) else it },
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

    /**
     * The draft of [chatKey] goes into a message dated [dateMs]. False when a copy is known to be in it and that
     * could not be noted. Where it cannot be told, it is sent: a copy that shows again is the smaller harm.
     */
    suspend fun sentIn(
        chatKey: String,
        dateMs: Long,
    ): Boolean {
        val held = notes.hash(chatKey)?.let { held(it) } ?: return true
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

    /** Before the draft of [from] moves to [to]: the notes of what it holds go with it. */
    suspend fun adopt(
        from: String,
        to: String,
    ): Boolean {
        val new = notes.hash(to)
        val held = notes.hash(from)?.let { held(it) }
        if (new == null || held == null) return true
        return notes.change { all -> all.copy(copies = all.copies.map { if (it in held) it.copy(chat = new) else it }) }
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
            ?.filter { it.chat == chat }
            ?.filter { entry -> statesOf(entry)?.all { it == SendState.DRAFT } != false }
            ?.toSet()

    /** Null when the text was never sent; an empty list when it was given back. What cannot be read may be out. */
    private suspend fun statesOf(entry: Copied): List<SendState>? {
        val date = entry.sentDateMs ?: return null
        val sends = records.read { it.sendsDated(date) }
        return sends?.map { it.state } ?: listOf(SendState.UNKNOWN)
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
