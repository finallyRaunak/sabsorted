package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.store.OutgoingSms
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.SendState

private val GONE = listOf(SendState.SENT, SendState.DELIVERED)

/**
 * The drafts that other apps left in Android's store. One is changed by nothing here, and is removed only when
 * the person has sent or cleared the copy made of it. Used under the send lock.
 */
@Suppress("TooManyFunctions") // Each is one thing done with these drafts.
internal class StoreDrafts(
    private val store: SendStore,
    private val records: SendRecords,
    private val copied: CopiedDrafts,
    private val keys: DraftKeys,
) {
    /**
     * The newest draft of [chatKey] to show. [threadIds] are the threads of the chat, for a draft that names no
     * address.
     */
    suspend fun find(
        chatKey: String,
        threadIds: Set<Long>,
    ): StoreDraft? {
        val done = copied.all().filter { it.isCleared || it.sentDateMs != null }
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

    fun isCopied(draft: StoreDraft) = copied.all().any { it.isOf(draft) && !it.isCleared }

    /** Noted before [body], the copy, is saved. False when it could not be noted: then it is not to be saved. */
    fun note(
        chatKey: String,
        draft: StoreDraft,
        body: String,
    ): Boolean =
        copied.change { all ->
            val entry = Copied(chatKey, draft.id, draft.dateMs, printOf(draft), pending = printOf(body))
            all.filterNot { it.isOf(draft) } + entry
        }

    /**
     * Keeps the notes of [chatKey] whose copy is in [body], its draft now, and drops the others: the save of
     * theirs failed or the process ended before it, and their drafts were never taken over.
     */
    fun confirm(
        chatKey: String,
        body: String?,
    ) {
        val print = body?.let(::printOf)
        copied.change { all ->
            all.mapNotNull {
                when {
                    it.chatKey != chatKey || it.pending == null -> it
                    it.pending == print -> it.copy(pending = null)
                    else -> null
                }
            }
        }
    }

    /** The draft of [chatKey] goes into a message dated [dateMs]. */
    suspend fun sentIn(
        chatKey: String,
        dateMs: Long,
    ): Boolean = changeHeld(chatKey) { it.copy(sentDateMs = dateMs) }

    /** The person emptied the draft of [chatKey]. */
    suspend fun cleared(chatKey: String) {
        changeHeld(chatKey) { it.copy(isCleared = true) }
        removeDone()
    }

    /** Removes the drafts whose copy was cleared, or has been sent. One that stays is tried again next time. */
    suspend fun removeDone() {
        val done = copied.all().filter { it.isCleared || isSent(it) }
        val drafts = if (done.isEmpty()) null else all()
        if (drafts == null) return
        val gone = done.filter { entry -> drafts.firstOrNull { entry.isOf(it) }?.let(::remove) != false }
        copied.change { it - gone.toSet() }
    }

    /** The notes of [chatKey] whose text is still in the draft: not sent, or given back since. */
    private suspend fun changeHeld(
        chatKey: String,
        change: (Copied) -> Copied,
    ): Boolean {
        val held =
            copied
                .all()
                .filter { it.chatKey == chatKey && !it.isCleared }
                .filter { entry -> statesOf(entry)?.all { it == SendState.DRAFT } != false }
                .toSet()
        return copied.change { all -> all.map { if (it in held) change(it) else it } }
    }

    /** Null when the text was never sent; an empty list when it was given back. What cannot be read may be out. */
    private suspend fun statesOf(entry: Copied): List<SendState>? =
        entry.sentDateMs?.let { date -> records.read { it.statesAt(entry.chatKey, date) } ?: listOf(SendState.UNKNOWN) }

    private suspend fun isSent(entry: Copied): Boolean {
        val states = statesOf(entry)
        return !states.isNullOrEmpty() && states.all { it in GONE }
    }

    private fun remove(draft: StoreDraft): Boolean {
        val sms = OutgoingSms(draft.address, draft.body, draft.dateMs, draft.subId)
        return (store.deleteDraft(smsRef(draft.id), sms) as? StoreAnswer.Rows)?.value == true
    }

    private fun all(): List<StoreDraft>? = (store.drafts() as? StoreAnswer.Rows)?.value
}
