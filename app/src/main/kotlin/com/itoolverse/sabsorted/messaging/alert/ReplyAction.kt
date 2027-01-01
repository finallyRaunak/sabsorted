// An answer typed into an alert. It is handed over at most once, and what does not go is kept and told.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.Looked
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import com.itoolverse.sabsorted.messaging.send.OpenReply
import com.itoolverse.sabsorted.messaging.send.Replied
import com.itoolverse.sabsorted.messaging.send.ReplyJournal
import com.itoolverse.sabsorted.messaging.send.ReplyNotices
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.ReplyStamp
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
    isHandedIn: suspend (chatKey: String, handIn: String) -> Boolean,
    private val notices: ReplyNotices,
    private val read: ReadAction,
    private val settling: AlertSettling,
    private val refresh: (tag: String) -> Unit,
    privacy: () -> AlertPrivacy?,
    isReduced: () -> Boolean,
) {
    private val answers = Answers(replies, messages, sims, simFor, keys, keepDraft, isHandedIn, privacy, isReduced)

    /** One answer at a time. */
    private val order = Mutex()

    /** What this process has handed over. */
    private val done = HashSet<String>()

    /** The ids of the answers claimed by [reply] or [recover]: whoever adds an id has it, the other leaves it. */
    private val begun: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** The ids this process gave out. An open answer with another id is one that an ended process left. */
    private val given: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    suspend fun reply(want: AlertWant) {
        val row = want.key as? AlertKey.Row
        val text = want.text
        if (row == null || text.isNullOrBlank()) return show(want.tag)
        val left = leftOf(want, text)
        val stamp =
            left?.stamp ?: replies.stamp().also {
                given += it.id
                begun += it.id
            }
        val asTyped = left ?: OpenReply(stamp, want.tag, want.heard, want.chatKey, text)
        if (left == null) open.add(asTyped)
        order.withLock { answer(want, row, asTyped, isLeft = left != null) }
    }

    // The same intent given again to a new process is the same answer, under the stamp it was first given. Not
    // where the answer was let go and its send surely did not go: then this may be another try. What went, or may
    // have, is the same answer however old its note is by the clock.
    private suspend fun leftOf(
        want: AlertWant,
        text: String,
    ): OpenReply? {
        val left =
            open.all().firstOrNull {
                it.stamp.id !in given && it.tag == want.tag && it.heard == want.heard && it.text == text
            } ?: return null
        val isSame = taken.stampOf(whatOf(left)) != null || !isNotSent(replies.look(left.stamp))
        // Claimed last: [recover] may have come to it during the look.
        return left.takeIf { isSame && begun.add(it.stamp.id) }
    }

    private fun isNotSent(saved: Looked) =
        saved is Looked.Found && saved.outcome.end == Replied.KEPT && saved.outcome.isSure

    /** At the start of a process: keeps and tells each answer that an ended one did not finish. Sends nothing. */
    suspend fun recover() =
        order.withLock {
            // Claimed one at a time: a [reply] may take up a later one while an earlier one is restored.
            open.all().forEach { if (begun.add(it.stamp.id)) restore(it) }
        }

    private suspend fun answer(
        want: AlertWant,
        row: AlertKey.Row,
        reply: OpenReply,
        isLeft: Boolean,
    ) {
        val what = whatOf(reply)
        if (what in done) {
            open.remove(reply.stamp.id)
            return show(want.tag)
        }
        val noted = taken.stampOf(what)
        val isFirst = claim(what, reply.stamp, noted)
        // What an ended process left may be saved, also where its note has grown too old.
        val earlier = noted ?: reply.stamp.takeIf { isLeft }
        val found = answers.find(row)
        val message = found.answerable()
        val sim = NamedSim(want.subId, want.isSimShown)
        val (chatKey, answered) = answers.typed(reply, sim, found, earlier, isFirst)
        // An answer that an ended process left, with nothing to say of it here, may still have to be kept.
        val isOpen = answered == Answered.Unknown || (isLeft && answered == Answered.Nothing)
        val isDealtWith = !isOpen && conclude(what, chatKey, answered, (noted ?: reply.stamp).hasId)
        // Where it is not known, or the person could not be told, the next start sees to it.
        if (isDealtWith) open.remove(reply.stamp.id) else begun -= reply.stamp.id
        show(want.tag)
        // An answer counts as reading the message.
        val isKeptOrGone = answered is Answered.Ended && answered.end.end != Replied.LOST
        if (message != null && isKeptOrGone && read.mark(row)) settling.settle(want)
    }

    // Whether this try may hand over. Without the note the same intent could send twice: then it is only kept.
    // So is one whose sends are not known by an id.
    private fun claim(
        what: String,
        stamp: ReplyStamp,
        noted: ReplyStamp?,
    ): Boolean {
        if (noted == null) taken.begin(what, stamp) else begun += noted.id
        return noted == null && stamp.hasId && taken.stampOf(what) == stamp
    }

    private suspend fun restore(reply: OpenReply) {
        val what = whatOf(reply)
        val stamp = taken.stampOf(what) ?: reply.stamp
        val (chatKey, found) = answers.left(reply, stamp)
        // Given up only once the person has been told: they can type it again.
        val answered = if (found == Answered.Unknown && open.isOld(reply)) Answered.LOST else found
        val isDealtWith = answered != Answered.Unknown && conclude(what, chatKey, answered, stamp.hasId)
        if (isDealtWith) open.remove(reply.stamp.id) else begun -= reply.stamp.id
    }

    // What is noted of an answer, and what the person is told. False where the telling failed.
    private suspend fun conclude(
        what: String,
        chatKey: String?,
        answered: Answered,
        isKnown: Boolean,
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
                    answered.isToChoose && chatKey != null -> notices.chooseSim(chatKey, end.sendId)
                    else -> notices.unsent(chatKey, end.sendId, end.isSure && isKnown)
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
    private inline fun quietly(work: () -> Unit) = runCatching(work).isSuccess
}

private fun whatOf(reply: OpenReply) = listOf("alert", reply.tag, reply.heard, reply.text).joinToString("\u0000")
