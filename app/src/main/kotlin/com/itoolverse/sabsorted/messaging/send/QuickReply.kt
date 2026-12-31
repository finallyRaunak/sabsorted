package com.itoolverse.sabsorted.messaging.send

import android.content.Intent
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/** The same number and text this soon after is the same choice, given twice. */
private const val TWICE_MS = 10_000L
private const val NO_NOTE = ""

/** `SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX`, and the older name that AOSP Messaging reads. */
private val SIM_EXTRAS = listOf("android.telephony.extra.SUBSCRIPTION_INDEX", "subscription")

/** What the call screen asks. [subId] is the SIM it names; [isAgain], that the request was given before. */
class ReplyCall(
    val link: String?,
    val text: String,
    val isCut: Boolean,
    val subId: Int?,
    val isAgain: Boolean,
) {
    override fun toString() = "ReplyCall(content hidden)"
}

/** Never throws. */
fun replyCall(
    intent: OutsideIntent,
    isAgain: Boolean,
): ReplyCall {
    fun extra(name: String) = runCatching { intent.extra(name) }.getOrNull()
    val written =
        runCatching { (extra(Intent.EXTRA_TEXT) as? CharSequence)?.let { it.take(MOST_TEXT + 1).toString() } }
            .getOrNull()
            .orEmpty()
    val named = SIM_EXTRAS.mapNotNull { extra(it) as? Int }.distinct()
    val isCut = written.length > MOST_TEXT
    return ReplyCall(intent.link, written.take(MOST_TEXT), isCut, named.singleOrNull(), isAgain)
}

/** What the person is told of a quick reply. LOST is never told as one that was kept. */
interface ReplyNotices {
    /** Kept in the chat; a SIM is to be chosen. */
    fun chooseSim(chatKey: String)

    /** Kept in the chat or its draft, and not sent, or not known to be. */
    fun unsent(
        chatKey: String?,
        sendId: Long?,
    )

    /** Not sent, and not kept. */
    fun lost(chatKey: String?)
}

/** [lost] is given apart: the alerts have no kind that says a text was not kept. */
class AlertReplyNotices(
    private val alerts: MessageAlerts,
    private val lost: (String?) -> Unit,
) : ReplyNotices {
    override fun chooseSim(chatKey: String) = alerts.problem(problem(ProblemKind.CHOOSE_SIM, null), chatKey)

    override fun unsent(
        chatKey: String?,
        sendId: Long?,
    ) = alerts.problem(problem(ProblemKind.UNSENT, sendId), chatKey)

    override fun lost(chatKey: String?) = lost.invoke(chatKey)

    private fun problem(
        kind: ProblemKind,
        id: Long?,
    ) = AlertKey.Problem(kind, id ?: Random.nextLong(1, Long.MAX_VALUE))
}

/**
 * "Reply with a message" on the call screen: the person's choice there is the tap on Send (SEND-15). It is
 * handed over at most once. With one SIM that one is used; with two, the one the call names; and where that
 * cannot be told, nothing is sent and the text waits in the chat. A request given again is only kept.
 */
class QuickReply(
    private val replies: ReplySends,
    private val sims: () -> List<Sim>?,
    private val keys: DraftKeys,
    private val journal: ReplyJournal,
    private val notices: ReplyNotices,
    private val elapsedMs: () -> Long,
) {
    /** One request at a time, in the order they came: the service ends by the last one. */
    private val order = Mutex()
    private val answered = HashMap<String, Long>()

    private class Asked(
        val reply: Reply,
        /** Two or more SIMs, or none known, and the call names none of them. */
        val isToChoose: Boolean,
        /** Some of those named are no numbers. */
        val hasOthers: Boolean,
    )

    /** [end] ends the request with Android; it is called once the text is saved and the person told. */
    suspend fun handle(
        call: ReplyCall,
        end: () -> Unit,
    ) = order.withLock {
        val finished = orNull { answer(call) }
        // Failed where nothing may have been saved: told as the worse of the two.
        if (finished == null) tell { notices.lost(null) }
        end()
        // Only now: a process that ends before this is given the request again, and finds the note.
        if (!finished.isNullOrEmpty()) journal.done(finished)
    }

    // What the note of this request is kept under, empty where none was made.
    private suspend fun answer(call: ReplyCall): String {
        val link = readLink(call.link)
        val named =
            link
                ?.recipients
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val numbers = named.mapNotNull(::asNumber).distinct()
        val what = numbers.joinToString(",") + "\u0000" + call.text
        val isNothing = call.text.isBlank() || (numbers.isNotEmpty() && !call.isAgain && isTwice(what))
        if (!isNothing && numbers.isEmpty()) tell { notices.lost(null) }
        if (isNothing || numbers.isEmpty()) return NO_NOTE
        val isWhole = !call.isCut && link?.isPathCut == false && numbers.size <= MOST_RECIPIENTS
        val asked = asked(call, numbers.take(MOST_RECIPIENTS), isWhole, named.any { asNumber(it) == null })
        val date = (if (call.isAgain) journal.dateOf(what) else null) ?: replies.date()
        if (!call.isAgain) journal.begin(what, date)
        tell(asked, attempt(asked.reply, date, call.isAgain), call.isAgain)
        answered[what] = elapsedMs()
        return what
    }

    private fun isTwice(what: String) = answered[what]?.let { elapsedMs() - it < TWICE_MS } == true

    private suspend fun asked(
        call: ReplyCall,
        numbers: List<String>,
        isWhole: Boolean,
        hasOthers: Boolean,
    ): Asked {
        val active = runCatching { sims() }.getOrNull()
        val sim =
            active?.singleOrNull()?.subId
                ?: call.subId?.takeIf { named -> active.orEmpty().any { it.subId == named } }
        // Part of a text, or of those it is for, is not sent.
        val subId = sim.takeIf { isWhole }
        val chatKey =
            orNull { if (numbers.size > 1) keys.chatKeyNow(numbers) else keys.chatKey(numbers.first(), subId) }
                ?: numbers.joinToString(",")
        val isToChoose = isWhole && subId == null && active?.isEmpty() != true
        return Asked(Reply(chatKey, numbers, call.text, subId), isToChoose, hasOthers)
    }

    // After a failure nobody expected, what was saved is looked for and the rest kept. Nothing is sent by that.
    private suspend fun attempt(
        reply: Reply,
        dateMs: Long,
        isAgain: Boolean,
    ): ReplyOutcome =
        orNull { if (isAgain) replies.settle(reply, dateMs) else replies.send(reply, dateMs) }
            ?: orNull { replies.settle(reply, dateMs) }
            ?: ReplyOutcome(Replied.LOST)

    private fun tell(
        asked: Asked,
        outcome: ReplyOutcome,
        isAgain: Boolean,
    ) {
        val chatKey = asked.reply.chatKey
        tell {
            when {
                outcome.end == Replied.LOST -> notices.lost(chatKey)
                outcome.end == Replied.KEPT && asked.isToChoose && !isAgain -> notices.chooseSim(chatKey)
                outcome.end != Replied.HANDED_ON || asked.hasOthers -> notices.unsent(chatKey, outcome.sendId)
            }
        }
    }

    // An alert that fails must not leave the request open.
    private fun tell(notice: () -> Unit) {
        runCatching(notice)
    }
}
