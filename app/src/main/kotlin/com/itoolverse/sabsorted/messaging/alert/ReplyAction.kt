// An answer typed into an alert. It is handed over at most once, and what does not go is kept and told.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import com.itoolverse.sabsorted.messaging.send.OpenReply
import com.itoolverse.sabsorted.messaging.send.Replied
import com.itoolverse.sabsorted.messaging.send.ReplyJournal
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * [open] is written first of all, before anything is waited for: what an ended process leaves there is kept and
 * told by [recover], which never sends. [taken] notes an answer before it is worked on, so that the same intent
 * given again sends nothing; it is the journal of the quick replies. Only an answer that was handed over stays
 * noted: one that was kept or refused may be typed again. A group's answer is never sent from here, as separate
 * SMS or otherwise: it is kept as the group's draft.
 */
@Suppress("LongParameterList") // Each is a part of the phone or of the sender.
class ReplyAction(
    private val replies: ReplySends,
    messages: MessageStore,
    sims: () -> List<Sim>?,
    simFor: suspend (chatKey: String) -> SimAnswer,
    keys: DraftKeys,
    private val taken: ReplyJournal,
    private val open: OpenReplies,
    keepDraft: suspend (chatKey: String, recipients: List<String>, body: String, handIn: String) -> Boolean,
    private val notices: ReplyNotices,
    private val read: ReadAction,
    private val settling: AlertSettling,
    private val refresh: (tag: String) -> Unit,
    privacy: () -> AlertPrivacy?,
    isReduced: () -> Boolean,
) {
    private val answers = Answers(replies, messages, sims, simFor, keys, keepDraft, privacy, isReduced)

    /** One answer at a time. */
    private val order = Mutex()

    /** What this process has handed over. */
    private val done = HashSet<String>()

    /** The dates of the answers this process took: [recover] leaves them alone. */
    private val begun: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    suspend fun reply(want: AlertWant) {
        val row = want.key as? AlertKey.Row
        val text = want.text
        if (row == null || text.isNullOrBlank()) return show(want.tag)
        val date = replies.date()
        begun += date
        val asTyped = OpenReply(date, want.tag, want.heard, want.chatKey, text)
        open.add(asTyped)
        order.withLock { answer(want, row, asTyped) }
    }

    /** At the start of a process: keeps and tells each answer that an ended one did not finish. Sends nothing. */
    suspend fun recover() =
        order.withLock {
            open.all().filterNot { it.dateMs in begun }.forEach { restore(it) }
        }

    private suspend fun answer(
        want: AlertWant,
        row: AlertKey.Row,
        reply: OpenReply,
    ) {
        val what = whatOf(reply)
        if (what in done) {
            open.remove(reply.dateMs)
            return show(want.tag)
        }
        val noted = taken.dateOf(what)
        if (noted == null) taken.begin(what, reply.dateMs) else begun += noted
        // Without the note the same intent could send twice: then it is only kept.
        val isFirst = noted == null && taken.dateOf(what) == reply.dateMs
        val found = answers.find(row)
        val message = found.answerable()
        val (chatKey, answered) = answers.typed(reply, want.subId, found, noted, isFirst)
        val isDealtWith = answered != Answered.Unknown && conclude(what, chatKey, answered)
        // Where it is not known, or the person could not be told, the next start sees to it.
        if (isDealtWith) open.remove(reply.dateMs) else begun -= reply.dateMs
        show(want.tag)
        // An answer counts as reading the message.
        val isKeptOrGone = answered is Answered.Ended && answered.end.end != Replied.LOST
        if (message != null && isKeptOrGone && read.mark(row)) settling.settle(want)
    }

    private suspend fun restore(reply: OpenReply) {
        val what = whatOf(reply)
        val date = taken.dateOf(what) ?: reply.dateMs
        val (chatKey, answered) = answers.left(reply, date)
        if (answered != Answered.Unknown && conclude(what, chatKey, answered)) open.remove(reply.dateMs)
    }

    // What is noted of an answer, and what the person is told. False where the telling failed.
    private fun conclude(
        what: String,
        chatKey: String?,
        answered: Answered,
    ): Boolean {
        if (answered !is Answered.Ended) return true
        val end = answered.end
        val isHandedOver = end.end == Replied.HANDED_ON || end.end == Replied.PARTLY
        if (isHandedOver) done += what
        val isTold =
            quietly {
                when {
                    end.end == Replied.LOST -> notices.lost(chatKey)
                    end.end == Replied.HANDED_ON -> Unit
                    answered.isToChoose && chatKey != null -> notices.chooseSim(chatKey)
                    else -> notices.unsent(chatKey, end.sendId, end.isSure)
                }
            }
        // Kept or refused, the same text typed again is a new answer.
        if (!isHandedOver) taken.done(what)
        return isTold
    }

    private fun show(tag: String) {
        quietly { refresh(tag) }
    }

    // Neither an alert that fails to post nor one that fails to say so may end the work.
    private fun quietly(work: () -> Unit) = runCatching(work).isSuccess
}

private fun whatOf(reply: OpenReply) = listOf("alert", reply.tag, reply.heard, reply.text).joinToString("\u0000")
