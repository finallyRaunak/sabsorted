package com.itoolverse.sabsorted.messaging.send

import android.content.Intent
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/** The same number, text and SIM coming this soon after one that was sent is that choice, given twice. */
private const val TWICE_MS = 2_000L
private const val NO_NOTE = ""

/** `SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX`, and the older name that AOSP Messaging reads. */
private val SIM_EXTRAS = listOf("android.telephony.extra.SUBSCRIPTION_INDEX", "subscription")

/**
 * What the call screen asks. [subId] is the SIM it names; [isAgain], that the request was given before;
 * [cameMs], the time since boot when it came; [isUnreadable], that there is a text and it cannot be read.
 */
@Suppress("LongParameterList") // Each is one thing the request says.
class ReplyCall(
    val link: String?,
    val text: String,
    val isCut: Boolean,
    val subId: Int?,
    val isAgain: Boolean,
    val cameMs: Long,
    val isUnreadable: Boolean,
    /** The request names a SIM, and which one cannot be told: [subId] is then null. */
    val isSimUnclear: Boolean = false,
) {
    override fun toString() = "ReplyCall(content hidden)"
}

/** Never throws. */
fun replyCall(
    intent: OutsideIntent,
    isAgain: Boolean,
    cameMs: Long,
): ReplyCall {
    fun extra(name: String) = runCatching { intent.extra(name) }
    val read =
        extra(Intent.EXTRA_TEXT).mapCatching { value ->
            val text = value as CharSequence?
            text?.take(MOST_TEXT + 1)?.toString().orEmpty()
        }
    val written = read.getOrDefault("")
    val sims = SIM_EXTRAS.map { simNamed(extra(it)) }.filter { it != NamedId.None }
    val ids = sims.map { (it as? NamedId.Id)?.subId }.distinct()
    return ReplyCall(
        link = intent.link,
        text = written.take(MOST_TEXT),
        isCut = written.length > MOST_TEXT,
        subId = ids.singleOrNull(),
        isAgain = isAgain,
        cameMs = cameMs,
        isUnreadable = read.isFailure,
        isSimUnclear = ids.size > 1 || null in ids,
    )
}

/** What one extra says of the SIM. */
private sealed interface NamedId {
    data class Id(
        val subId: Int,
    ) : NamedId

    data object None : NamedId

    /** Something is named, and it is no id of a SIM. */
    data object Unclear : NamedId
}

private fun simNamed(read: Result<Any?>) = read.fold(::namedBy) { NamedId.Unclear }

// Ids of SIMs count from zero: a negative one is Android's way of saying none. A dialer may give a Long.
private fun namedBy(value: Any?): NamedId {
    val number = (value as? Int)?.toLong() ?: value as? Long
    return when (number) {
        null -> if (value == null) NamedId.None else NamedId.Unclear
        in 0L..Int.MAX_VALUE -> NamedId.Id(number.toInt())
        in Int.MIN_VALUE..-1L -> NamedId.None
        else -> NamedId.Unclear
    }
}

/** What the person is told of a quick reply. LOST is never told as one that was kept. */
interface ReplyNotices {
    /** Kept in the chat; a SIM is to be chosen. [sendId] is of the send that waits for it, where there is one. */
    suspend fun chooseSim(
        chatKey: String,
        sendId: Long?,
    )

    /** Kept in the chat or its draft, and not sent, or not known to be. */
    suspend fun unsent(
        chatKey: String?,
        sendId: Long?,
        isSure: Boolean,
    )

    /** Not sent, and not kept. */
    fun lost(chatKey: String?)
}

/**
 * The alerts of a send are posted by [failed], which takes them away again. [lost] is given apart: the alerts
 * have no kind that says a text was not kept.
 */
class AlertReplyNotices(
    private val failed: FailedSends,
    private val lost: (String?) -> Unit,
) : ReplyNotices {
    override suspend fun chooseSim(
        chatKey: String,
        sendId: Long?,
    ) = failed.post(problem(ProblemKind.CHOOSE_SIM, sendId), chatKey, isSure = false, isOfSend = sendId != null)

    override suspend fun unsent(
        chatKey: String?,
        sendId: Long?,
        isSure: Boolean,
    ) = failed.post(problem(ProblemKind.UNSENT, sendId), chatKey, isSure, isOfSend = sendId != null)

    override fun lost(chatKey: String?) = lost.invoke(chatKey)

    private fun problem(
        kind: ProblemKind,
        id: Long?,
    ) = AlertKey.Problem(kind, id ?: Random.nextLong(1, Long.MAX_VALUE))
}

/**
 * "Reply with a message" on the call screen: the person's choice there is the tap on Send (SEND-15). It is
 * handed over at most once. It goes on the SIM the call names; where it names none, on the only SIM; and where
 * that SIM is not there or cannot be told, nothing is sent and the text waits in the chat. A request given again
 * is only kept, and so is every one while the app is in its reduced state.
 */
class QuickReply(
    private val replies: ReplySends,
    private val sims: () -> List<Sim>?,
    private val keys: DraftKeys,
    private val journal: ReplyJournal,
    private val notices: ReplyNotices,
    private val isReduced: () -> Boolean,
) {
    /** What a request is saved under. [isOld]: by a note over the age at which notes are let go. */
    private class Noted(
        val stamp: ReplyStamp,
        val isOld: Boolean = false,
    )

    /** One request at a time, in the order they came: the service ends by the last one. */
    private val order = Mutex()

    /** When the replies that were sent came. */
    private val sent = HashMap<String, Long>()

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
        val written =
            link
                ?.recipients
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        val numbers = written.mapNotNull(::asNumber).distinct()
        // A SIM that cannot be told is not the same choice as none named.
        val sim = if (call.isSimUnclear) "?" else call.subId
        val what = listOf(numbers.joinToString(","), sim, call.text).joinToString("\u0000")
        val isNothing = !call.isUnreadable && (call.text.isBlank() || isTwice(what, call))
        val isNobody = call.isUnreadable || numbers.isEmpty()
        if (!isNothing && isNobody) tell { notices.lost(null) }
        if (isNothing || isNobody) return NO_NOTE
        val isWhole = !call.isCut && link?.isPathCut == false && numbers.size <= MOST_RECIPIENTS
        val noted = noteOf(what, call.isAgain)
        val asked = asked(call, numbers.take(MOST_RECIPIENTS), isWhole, written.any { asNumber(it) == null })
        val outcome = attempt(asked.reply, noted.stamp, call.isAgain)
        // Handed over to any of them: the same again at once would reach that one twice.
        if (outcome.end == Replied.HANDED_ON || outcome.end == Replied.PARTLY) sent[what] = call.cameMs
        tell(asked, outcome, call.isAgain, noted)
        return what
    }

    private fun isTwice(
        what: String,
        call: ReplyCall,
    ) = !call.isAgain && sent[what]?.let { call.cameMs - it < TWICE_MS } == true

    // What this request is saved under, noted before anything is done with it.
    private suspend fun noteOf(
        what: String,
        isAgain: Boolean,
    ): Noted {
        // An older note of the same is of another request, and must not stand for this one.
        if (!isAgain) journal.done(what)
        // The note of a request given again counts however old the clock makes it: what it saved may have gone.
        val found = if (isAgain) journal.stampOf(what, isOld = true) else null
        if (found != null) return Noted(found, isOld = journal.stampOf(what) == null)
        // Given again with no note, its first try may have gone: it is saved as one of which nothing is known.
        val made = replies.stamp().let { if (isAgain) it.unknown() else it }
        journal.begin(what, made)
        return Noted(made)
    }

    private suspend fun asked(
        call: ReplyCall,
        numbers: List<String>,
        isWhole: Boolean,
        hasOthers: Boolean,
    ): Asked {
        val active = runCatching { sims() }.getOrNull()
        // The SIM the call names, or none: only where it names none does the one SIM of the phone stand for it.
        val sim =
            if (call.subId == null && !call.isSimUnclear) {
                active?.singleOrNull()?.subId
            } else {
                call.subId?.takeIf { named -> active.orEmpty().any { it.subId == named } }
            }
        // Something is wrong with the app itself: it sends nothing, and asks for no SIM.
        val isShut = runCatching { isReduced() }.getOrDefault(true)
        // Part of a text, or of those it is for, is not sent.
        val subId = sim.takeIf { isWhole && !isShut }
        // A number in local form is keyed by the country of a SIM, also where none is chosen to send on.
        val keySim = sim ?: active?.firstOrNull()?.subId
        val chatKey =
            if (numbers.size > 1) {
                // Several people are a chat of their own, never that of the first of them.
                orNull { keys.chatKeyNow(numbers) }
                    ?: orNull { keys.chatKeyOn(numbers, keySim) }
                    ?: numbers.sorted().joinToString(",")
            } else {
                orNull { keys.chatKey(numbers.first(), keySim) } ?: numbers.first()
            }
        val isToChoose = isWhole && !isShut && subId == null && active?.isEmpty() != true
        return Asked(Reply(chatKey, numbers, call.text, subId), isToChoose, hasOthers)
    }

    // After a failure nobody expected, what was saved is looked for and the rest kept. Nothing is sent by that.
    private suspend fun attempt(
        reply: Reply,
        stamp: ReplyStamp,
        isAgain: Boolean,
    ): ReplyOutcome =
        orNull { if (isAgain) replies.settle(reply, stamp) else replies.send(reply, stamp) }
            ?: orNull { replies.settle(reply, stamp) }
            ?: ReplyOutcome(Replied.LOST)

    private suspend fun tell(
        asked: Asked,
        outcome: ReplyOutcome,
        isAgain: Boolean,
        noted: Noted,
    ) {
        val chatKey = asked.reply.chatKey
        tell {
            when {
                outcome.end == Replied.LOST -> {
                    notices.lost(chatKey)
                }

                outcome.end == Replied.KEPT && asked.isToChoose && !isAgain -> {
                    notices.chooseSim(chatKey, outcome.sendId)
                }

                // An old note may be of an earlier request with the same words, and this one never handed over.
                outcome.end != Replied.HANDED_ON || asked.hasOthers || noted.isOld -> {
                    notices.unsent(
                        chatKey,
                        outcome.sendId,
                        outcome.isSure && noted.stamp.hasId,
                    )
                }
            }
        }
    }

    // An alert that fails must not leave the request open.
    private inline fun tell(notice: () -> Unit) {
        runCatching(notice)
    }
}
