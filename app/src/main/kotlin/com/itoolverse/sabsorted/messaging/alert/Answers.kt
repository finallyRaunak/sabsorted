// What an answer typed into an alert is for, and the ways of sending or keeping it.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.UNKNOWN_CHAT
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.messaging.send.DraftKeys
import com.itoolverse.sabsorted.messaging.send.Looked
import com.itoolverse.sabsorted.messaging.send.OpenReply
import com.itoolverse.sabsorted.messaging.send.Replied
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.ReplyOutcome
import com.itoolverse.sabsorted.messaging.send.ReplySends
import com.itoolverse.sabsorted.messaging.send.ReplyStamp
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SimAnswer

/** The person and, beside them, more than this: a group. */
private const val MOST_IN_A_PAIR = 2

/** The longest answer that is sent; a longer one is kept up to this and not sent in part. */
private const val MOST_SENT = 20_000

/** The message of an alert. [Gone]: an id used again is another message. */
internal sealed interface Find {
    class Shown(
        val message: StoredMessage,
    ) : Find

    data object Gone : Find

    data object Unreadable : Find
}

/** The message that is there and can be answered, or null. */
internal fun Find.answerable() = (this as? Find.Shown)?.message?.takeIf { canBeAnswered(it.sender.orEmpty()) }

/** How an answer ended. [Nothing] is to be said of it; or it is [Unknown] yet. */
internal sealed interface Answered {
    class Ended(
        val end: ReplyOutcome,
        val isToChoose: Boolean = false,
    ) : Answered

    data object Nothing : Answered

    data object Unknown : Answered

    companion object {
        val LOST = Ended(ReplyOutcome(Replied.LOST))
    }
}

internal class Asked(
    val chatKey: String,
    val recipients: List<String>,
    val text: String,
    val isToKeep: Boolean,
)

/** The SIM an alert names for its answer. [isShown] where its button showed which. */
internal class NamedSim(
    val subId: Int?,
    val isShown: Boolean,
)

@Suppress("LongParameterList") // Each is a part of the phone or of the sender.
internal class Answers(
    private val replies: ReplySends,
    private val messages: MessageStore,
    private val sims: () -> List<Sim>?,
    private val simFor: suspend (chatKey: String) -> SimAnswer,
    private val keys: DraftKeys,
    private val keepDraft: suspend (chatKey: String, recipients: List<String>, body: String, handIn: String) -> Boolean,
    private val isHandedIn: suspend (chatKey: String, handIn: String) -> Boolean,
    private val privacy: () -> AlertPrivacy?,
    private val isReduced: () -> Boolean,
) {
    /**
     * The answer just typed, to the message as it was [found]; [noted] is the stamp of an earlier try of the same.
     * Returns the chat it is for, as far as that is known, and how it ended.
     */
    suspend fun typed(
        reply: OpenReply,
        sim: NamedSim,
        found: Find,
        noted: ReplyStamp?,
        isFirst: Boolean,
    ): Pair<String?, Answered> {
        val before = if (noted == null) Looked.Nothing else replies.look(noted)
        val message = found.answerable()
        var chatKey = reply.chatKey
        val stamp = noted ?: reply.stamp
        val answered =
            unlessSaved(before) {
                when {
                    message != null -> {
                        val asked = asked(message, reply.text)
                        chatKey = asked.chatKey
                        if (asked.isToKeep) {
                            keep(asked, handIn(reply, stamp))
                        } else {
                            keptBefore(asked, handIn(reply, stamp)) ?: send(asked, sim, stamp, isFirst)
                        }
                    }

                    // The store cannot say whether the message is there: the text goes to the chat the alert named.
                    found == Find.Unreadable -> {
                        keepIn(reply.chatKey, reply.text, handIn(reply, stamp))
                    }

                    // Taken before, and the message is gone since: there is nothing more to say of it.
                    noted != null -> {
                        Answered.Nothing
                    }

                    else -> {
                        Answered.LOST
                    }
                }
            }
        return chatKey to answered
    }

    /** An answer an ended process left, saved under [stamp] if at all: it is kept, and nothing is sent. */
    suspend fun left(
        reply: OpenReply,
        stamp: ReplyStamp,
    ): Pair<String?, Answered> {
        var chatKey = reply.chatKey
        val answered =
            unlessSaved(replies.look(stamp)) {
                val row = markedKey(reply.tag) as? AlertKey.Row
                val message = row?.let { find(it) }?.answerable()
                if (message == null) {
                    keepIn(reply.chatKey, reply.text, handIn(reply, stamp))
                } else {
                    val asked = asked(message, reply.text)
                    chatKey = asked.chatKey
                    val handIn = handIn(reply, stamp)
                    if (asked.isToKeep) keep(asked, handIn) else keptBefore(asked, handIn) ?: keepUnsent(asked, stamp)
                }
            }
        return chatKey to answered
    }

    suspend fun find(row: AlertKey.Row): Find {
        val rows = orNull { messages.read(listOf(row.ref)) } as? StoreAnswer.Rows ?: return Find.Unreadable
        val shown = rows.value.firstOrNull { it.dateMs == row.arrivedMs && it.box.isIncoming }
        return shown?.let { Find.Shown(it) } ?: Find.Gone
    }

    suspend fun asked(
        message: StoredMessage,
        text: String,
    ): Asked {
        val sender = message.sender.orEmpty()
        val everyone = message.parties.map { it.address }.distinct()
        val isGroup = everyone.size > MOST_IN_A_PAIR
        val recipients = if (isGroup) everyone.sorted() else listOf(sender)
        val chatKey =
            if (isGroup) {
                orNull { keys.chatKeyNow(recipients) }
                    ?: orNull { keys.chatKeyOn(recipients, message.subId) }
                    ?: recipients.joinToString(",")
            } else {
                orNull { keys.chatKey(sender, message.subId) } ?: sender
            }
        // Under app lock, or before the app may read its settings, nothing is sent from an alert.
        val isShut = runCatching { privacy()?.appLock != false || isReduced() }.getOrDefault(true)
        val isToKeep = isGroup || isShut || text.length > MOST_SENT
        return Asked(chatKey, recipients, text.take(MOST_SENT), isToKeep)
    }

    /** As the chat's draft. */
    suspend fun keep(
        asked: Asked,
        handIn: String,
    ): Answered {
        val isKept = orNull { keepDraft(asked.chatKey, asked.recipients, asked.text, handIn) } == true
        return Answered.Ended(ReplyOutcome(if (isKept) Replied.KEPT else Replied.LOST, isSure = true))
    }

    // A process that ended may have kept this very answer as the draft, for a reason that is gone since. It is
    // then neither sent nor kept again. In doubt it goes on: kept twice is better than lost.
    private suspend fun keptBefore(
        asked: Asked,
        handIn: String,
    ): Answered? =
        Answered
            .Ended(ReplyOutcome(Replied.KEPT, isSure = true))
            .takeIf { orNull { isHandedIn(asked.chatKey, handIn) } == true }

    /** With only the chat's key to go by, which has one person to a line. */
    suspend fun keepIn(
        chatKey: String?,
        text: String,
        handIn: String,
    ): Answered {
        val recipients =
            chatKey
                ?.takeUnless { it == UNKNOWN_CHAT }
                ?.split('\n')
                ?.map { it.substringAfter(':') }
                ?.filter { it.isNotBlank() }
        if (chatKey == null || recipients.isNullOrEmpty()) return Answered.LOST
        return keep(Asked(chatKey, recipients, text.take(MOST_SENT), isToKeep = true), handIn)
    }

    /** As a send that did not go, in the chat. Nothing is handed over. */
    suspend fun keepUnsent(
        asked: Asked,
        stamp: ReplyStamp,
    ): Answered {
        val reply = Reply(asked.chatKey, asked.recipients, asked.text, null)
        val end = orNull { replies.settle(reply, stamp) }
        return if (end == null || end.end == Replied.LOST) onRecord(stamp) else Answered.Ended(end)
    }

    /** Hands over where [isFirst]; else only settles what an earlier try of the same left. */
    suspend fun send(
        asked: Asked,
        named: NamedSim,
        stamp: ReplyStamp,
        isFirst: Boolean,
    ): Answered {
        val active = runCatching { sims() }.getOrNull()
        val subId = simFor.pick(asked.chatKey, named, active)
        val reply = Reply(asked.chatKey, asked.recipients, asked.text, subId)
        val tried = orNull { if (isFirst) replies.send(reply, stamp) else replies.settle(reply, stamp) }
        val settled = tried ?: orNull { replies.settle(reply, stamp) }
        // A send that is still on its way is not told as one that did not go.
        val saved = if (isFirst && tried != null) null else replies.look(stamp) as? Looked.Found
        val end = saved?.outcome?.takeIf { it.end == Replied.HANDED_ON } ?: settled
        // After a failure on the way, or of an earlier try, it may have gone: only the database can say not.
        val isInDoubt = end == null || (end.end == Replied.LOST && (tried == null || !isFirst))
        return if (end == null || isInDoubt) {
            onRecord(stamp)
        } else {
            Answered.Ended(end, isToChoose = isFirst && subId == null && active?.isEmpty() != true)
        }
    }

    private suspend fun onRecord(stamp: ReplyStamp): Answered =
        when (val saved = replies.look(stamp)) {
            is Looked.Found -> Answered.Ended(saved.outcome)
            Looked.Nothing -> Answered.LOST
            Looked.Unknown -> Answered.Unknown
        }
}

/*
 * The SIM the alert names, if it is still there. A SIM the button showed was chosen by the tap. Any other, such as
 * that of an alert built with one SIM, must also be the one the chat would use now.
 */
private suspend fun (suspend (String) -> SimAnswer).pick(
    chatKey: String,
    named: NamedSim,
    active: List<Sim>?,
): Int? {
    val subId = named.subId?.takeIf { id -> active.orEmpty().any { it.subId == id } } ?: return null
    val isTheChats = named.isShown || (orNull { this(chatKey) } as? SimAnswer.Use)?.subId == subId
    return subId.takeIf { isTheChats }
}

// Names one answer to the drafts, so that it is not added twice. By its id, not its text: the same words typed
// again are another answer. Nor by its date, which the clock can give twice.
private fun handIn(
    reply: OpenReply,
    stamp: ReplyStamp,
) = "alert ${reply.tag} ${reply.heard} ${stamp.id}"

// [otherwise] only where nothing of the answer is saved yet.
private suspend fun unlessSaved(
    saved: Looked,
    otherwise: suspend () -> Answered,
): Answered =
    when (saved) {
        is Looked.Found -> Answered.Ended(saved.outcome)
        Looked.Unknown -> Answered.Unknown
        Looked.Nothing -> otherwise()
    }
