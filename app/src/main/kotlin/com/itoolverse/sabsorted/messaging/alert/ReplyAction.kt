// An answer typed into an alert. It is handed over at most once, and what does not go is kept and told.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.Replied
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.ReplyJournal
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ReplyOutcome
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The person and, beside them, more than this: a group. */
private const val MOST_IN_A_PAIR = 2

/** The longest answer that is sent; a longer one is kept up to this and not sent in part. */
private const val MOST_SENT = 20_000

/**
 * [taken] notes each answer before anything is done with it, so that the same intent given again sends nothing;
 * it is the journal of the quick replies. [open] notes those that are not finished, for [recover]: Android does
 * not give the broadcast of an ended process again. A group's answer is never sent from here, as separate SMS or
 * otherwise: it is kept as the group's draft.
 */
@Suppress("LongParameterList") // Each is a part of the phone or of the sender.
class ReplyAction(
    private val replies: ReplySends,
    private val messages: MessageStore,
    private val sims: () -> List<Sim>?,
    private val simFor: suspend (chatKey: String) -> SimAnswer,
    private val keys: DraftKeys,
    private val taken: ReplyJournal,
    private val open: ReplyJournal,
    private val keepDraft: suspend (chatKey: String, recipients: List<String>, body: String, handIn: String) -> Boolean,
    private val notices: ReplyNotices,
    private val read: ReadAction,
    private val settling: AlertSettling,
    private val refresh: (tag: String) -> Unit,
    private val privacy: () -> AlertPrivacy?,
    private val isReduced: () -> Boolean,
) {
    /** One answer at a time. */
    private val order = Mutex()

    /** What this process has sent or kept. */
    private val done = HashSet<String>()

    /** The dates of the answers this process took: [recover] leaves them alone. */
    private val begun = HashSet<Long>()

    private class Asked(
        val chatKey: String,
        val recipients: List<String>,
        val text: String,
        val isToKeep: Boolean,
    )

    private class Answered(
        val end: ReplyOutcome,
        val isToChoose: Boolean = false,
    )

    suspend fun reply(want: AlertWant) =
        order.withLock {
            val row = want.key as? AlertKey.Row
            val text = want.text
            if (row != null && !text.isNullOrBlank()) answer(want, row, text) else show(want.tag)
        }

    /** At the start of a process: tells of each answer that an ended one took and did not finish. */
    suspend fun recover() =
        order.withLock {
            open.unfinished().filterNot { it in begun }.forEach { date ->
                val saved = orNull { replies.look(date) }
                when {
                    saved == null -> quietly { notices.lost(null) }
                    saved.end != Replied.HANDED_ON -> quietly { notices.unsent(null, saved.sendId) }
                }
                open.forget(date)
            }
        }

    private suspend fun answer(
        want: AlertWant,
        row: AlertKey.Row,
        text: String,
    ) {
        val what = listOf("alert", want.tag, want.heard, text).joinToString("\u0000")
        if (what in done) return show(want.tag)
        val noted = taken.dateOf(what)
        val date = note(what, noted)
        val message = messages.shownBy(row)
        val isAnswerable = message != null && canBeAnswered(message.sender.orEmpty())
        var isLost = message != null || noted == null
        var isTold = true
        when {
            isAnswerable -> {
                val asked = asked(message, text)
                val answered =
                    if (asked.isToKeep) {
                        keep(asked, "alert ${want.tag} ${want.heard} ${asked.text.hashCode()}")
                    } else {
                        // Without the note the same intent could send twice: then it is only kept.
                        send(asked, want.subId, date, isFirst = noted == null && taken.dateOf(what) == date)
                    }
                isLost = answered.end.end == Replied.LOST
                if (!isLost) done += what
                isTold = tell(asked.chatKey, answered)
            }

            // Not where it was taken before and the message is gone since: there is nothing more to say of it.
            isLost -> {
                isTold = quietly { notices.lost(null) }
            }
        }
        if (isLost) taken.done(what)
        // Where the person could not be told, the next start tells.
        if (isTold) open.done(what) else begun -= date
        show(want.tag)
        // An answer counts as reading the message.
        if (isAnswerable && !isLost && read.mark(row)) settling.settle(want)
    }

    // Before anything else is done: from here on an end of the process is told at the next start.
    private suspend fun note(
        what: String,
        noted: Long?,
    ): Long {
        val date = noted ?: replies.date()
        begun += date
        open.begin(what, date)
        if (noted == null) taken.begin(what, date)
        return date
    }

    private suspend fun asked(
        message: StoredMessage?,
        text: String,
    ): Asked {
        val sender = message?.sender.orEmpty()
        val everyone =
            message
                ?.parties
                .orEmpty()
                .map { it.address }
                .distinct()
        val isGroup = everyone.size > MOST_IN_A_PAIR
        val recipients = if (isGroup) everyone.sorted() else listOf(sender)
        val chatKey =
            if (isGroup) {
                orNull { keys.chatKeyNow(recipients) }
                    ?: orNull { keys.chatKeyOn(recipients, message?.subId) }
                    ?: recipients.joinToString(",")
            } else {
                orNull { keys.chatKey(sender, message?.subId) } ?: sender
            }
        // Under app lock, or before the app may read its settings, nothing is sent from an alert.
        val isShut = runCatching { privacy()?.appLock != false || isReduced() }.getOrDefault(true)
        val isToKeep = isGroup || isShut || text.length > MOST_SENT
        return Asked(chatKey, recipients, text.take(MOST_SENT), isToKeep)
    }

    private suspend fun keep(
        asked: Asked,
        handIn: String,
    ): Answered {
        val isKept = orNull { keepDraft(asked.chatKey, asked.recipients, asked.text, handIn) } == true
        return Answered(ReplyOutcome(if (isKept) Replied.KEPT else Replied.LOST))
    }

    private suspend fun send(
        asked: Asked,
        named: Int?,
        dateMs: Long,
        isFirst: Boolean,
    ): Answered {
        val active = runCatching { sims() }.getOrNull()
        val subId = simFor.pick(asked.chatKey, named, active)
        val reply = Reply(asked.chatKey, asked.recipients, asked.text, subId)
        val tried =
            orNull { if (isFirst) replies.send(reply, dateMs) else replies.settle(reply, dateMs) }
                ?: orNull { replies.settle(reply, dateMs) }
                ?: ReplyOutcome(Replied.LOST)
        // A send that is still on its way is not told as one that did not go.
        val onItsWay = if (isFirst) null else orNull { replies.look(dateMs) }?.takeIf { it.end == Replied.HANDED_ON }
        val end = onItsWay ?: tried
        return Answered(end, isToChoose = isFirst && subId == null && active?.isEmpty() != true)
    }

    private fun tell(
        chatKey: String,
        answered: Answered,
    ) = quietly {
        val end = answered.end
        when {
            end.end == Replied.LOST -> notices.lost(chatKey)
            end.end == Replied.HANDED_ON -> Unit
            answered.isToChoose -> notices.chooseSim(chatKey)
            else -> notices.unsent(chatKey, end.sendId)
        }
    }

    private fun show(tag: String) {
        quietly { refresh(tag) }
    }

    // Neither an alert that fails to post nor one that fails to say so may end the work.
    private fun quietly(work: () -> Unit) = runCatching(work).isSuccess
}

/** The message the alert was of, or null: an id used again is another message. */
private suspend fun MessageStore.shownBy(row: AlertKey.Row): StoredMessage? =
    orNull {
        (read(listOf(row.ref)) as? StoreAnswer.Rows)
            ?.value
            ?.firstOrNull { it.dateMs == row.arrivedMs && it.box.isIncoming }
    }

// The SIM of the button, if it is still there. With none named, only the one SIM that the chat would use.
private suspend fun (suspend (String) -> SimAnswer).pick(
    chatKey: String,
    named: Int?,
    active: List<Sim>?,
): Int? {
    val only = named ?: active?.singleOrNull()?.subId
    val isThere = only != null && active.orEmpty().any { it.subId == only }
    val isTheChats = named != null || (orNull { this(chatKey) } as? SimAnswer.Use)?.subId == only
    return only.takeIf { isThere && isTheChats }
}
