package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.store.StoreDraft

/*
 * What a screen with a text box has to do, so that no text is lost and none comes back:
 *
 * 1. Before Drafts.open, take Drafts.boxRead as what the box has seen. The box saves nothing until open has
 *    answered; where it shows a draft, keep that one's seen and fromStore instead. open throws where our draft
 *    cannot be read, or is under an old key of the chat and cannot be moved: that is not an empty box. seen
 *    holds in the process that gave it alone: a box that is restored after one ended keeps what was typed
 *    aside, opens anew, and puts it after what open shows, or keeps one where the two are the same.
 * 2. Save only a box the person has changed since it last took an answer, with a version from Drafts.boxRead
 *    taken as the box is read, and the seen and fromStore it holds.
 * 3. A save answers with the draft as it is after it.
 *    SAVED with a draft: take its text, seen and fromStore; if the person has typed since, keep theirs, keep seen
 *    and fromStore as they were, and save again.
 *    SAVED with no draft: take the answer's seen, drop fromStore, keep what the person has typed since.
 *    OVERTAKEN: nothing to do.
 *    OUTDATED: the draft was sent, or cleared by another box, since this box took one, or the box's seen is
 *    from a process that ended. Nothing was saved. The box has both texts, its own and the answer's: it
 *    keeps the text it has, after the answer's where there is a draft, takes the answer's seen, drops
 *    fromStore, and tells the person; where the two are the same it keeps one. It is saved with their next
 *    change. A box's own clear never does this.
 *    NOT_SAVED: tell the person, keep the box as it is.
 * 4. Take what Drafts.observe gives only when the box has nothing unsaved and the seen given is greater than the
 *    box's. With something unsaved, save first.
 * 5. To send: save with isForSend, and call Sender.fromBox only when that answered SAVED, with the seen the box
 *    saved with. At the tap take Drafts.boxRead and Sender.leaves, pass them as tappedAt and tappedLeaves and
 *    empty the box: take both on the thread of the tap, before anything that waits. Where
 *    PictureSender.fromBox answers UseSms, call Sender.fromBox with the same seen and tappedAt and the answer's
 *    tappedLeaves; leaving the app between the two calls then still sends nothing.
 *    Save nothing until fromBox has answered. On Waiting, HandedOver, NotSent and GivenBack the box's seen is
 *    now tappedAt, with no fromStore. On every other answer nothing was taken: put the sent text back before what
 *    has been typed since, keep the seen and fromStore of before the tap, and save.
 */

/** The draft of a chat as the box is to show it. */
class ShownDraft(
    val recipients: List<String>,
    val body: String,
    val files: String?,
    /** Which state of the draft this is; greater for a later one. */
    val seen: Long,
    /** Set where this is the draft another app left in Android's store, which is not ours yet. */
    val fromStore: StoreDraft? = null,
) {
    override fun toString() = "ShownDraft(content hidden)"
}

/**
 * What the box holds. Empty [recipients] leave those of the draft. The files of a draft are not the box's to
 * save: a save keeps those there are, and an emptied text with files stays a draft. A file added or taken away
 * that the box has not taken an answer with makes a send from it answer "draft changed".
 */
@Suppress("LongParameterList") // One value for each thing the box knows.
class BoxText(
    val chatKey: String,
    val recipients: List<String>,
    val body: String,
    val seen: Long = 0,
    val fromStore: StoreDraft? = null,
    /** The save before a send: a shown draft of another app is then copied also when it was not edited. */
    val isForSend: Boolean = false,
) {
    override fun toString() = "BoxText(content hidden)"

    internal fun withoutStore() = BoxText(chatKey, recipients, body, seen, fromStore = null, isForSend)

    // The box holds a copy only when it showed that draft as it was copied: its app may have written it anew.
    internal fun holds(copy: StoreDraft?): Boolean {
        val shown = fromStore
        if (copy == null || shown == null) return false
        val isSameRow = copy.id == shown.id && copy.dateMs == shown.dateMs
        return isSameRow && copy.address == shown.address && copy.body == shown.body
    }
}

/**
 * [OVERTAKEN]: a later read of the box was saved or sent already. [OUTDATED]: the chat's draft was sent, or
 * cleared by another box, since this one took a draft, so its text may be that one, and it is not saved.
 */
enum class SaveEnd { SAVED, OVERTAKEN, OUTDATED, NOT_SAVED }

/** [draft] is that of the chat after the save, null for none. It says nothing when [end] is NOT_SAVED. */
class SaveResult(
    val end: SaveEnd,
    val draft: ShownDraft?,
    /** What the box has seen once it has taken this answer, also where there is no draft. */
    val seen: Long,
)
