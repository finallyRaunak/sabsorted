// What is found out about a saved or held message before its alert. Opens no database.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.decide
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.parser.QuickCheck
import java.time.Instant
import java.time.ZoneId

// Nothing may get out of receiving, and an error's text could quote the message.

/** One step of receiving: null when it failed. */
@Suppress("TooGenericExceptionCaught", "SwallowedException")
internal inline fun <T> receiving(work: () -> T): T? =
    try {
        Step.running(Step.RECEIVING, work)
    } catch (e: Throwable) {
        null
    }

internal fun judge(
    message: SavedMessage,
    parts: ReceiveParts,
    checks: BoundedCheck,
): Judged {
    val state = receiving { parts.alertStateFile().read() }
    val senderKey = receiving { state?.senderKeyOf(message.sender, message.subId, parts.numberFormatter()) }
    val chatKey = message.chat.let { if (it == null) receiving { chatKeyOf(message, state, parts) } else it.key }
    val isCovered = state != null && senderKey in state.spam && senderKey !in state.trusted
    val isAsked = message.sender != null || message.body != null
    val check = if (isAsked) quickCheck(message, isCovered, parts, checks) else null
    // Kept beyond this process: the alert goes to an ordinary channel, and its mark then says nothing of a code.
    if (isAsked && check == null) receiving { parts.alertFloor().noteUnchecked(message.arrivedAtMs) }
    // Without an answer it may be a code, and a code is not quietened.
    val isCode = if (check == null) isAsked else check.codes.isProtected
    val isRepeat = receiving { isRepeat(message, parts) } == true
    val way = receiving { decide(state, senderKey, chatKey, isCode, isRepeat) } ?: AlertWay.SOUND
    return if (check == null) {
        Judged(way, chatKey = chatKey)
    } else {
        Judged(way, check.channel, check.codes, chatKey)
    }
}

private fun quickCheck(
    message: SavedMessage,
    isCovered: Boolean,
    parts: ReceiveParts,
    checks: BoundedCheck,
): QuickCheck? =
    receiving {
        val at = Instant.ofEpochMilli(message.arrivedAtMs)
        val zone = ZoneId.systemDefault()
        checks.run {
            parts.messageSorter().quickCheck(message.sender, message.body.orEmpty(), at, zone, isCovered)
        }
    }

// The same function that keys a stored message, so that one chat is never two.
private fun chatKeyOf(
    message: SavedMessage,
    state: AlertState?,
    parts: ReceiveParts,
): String {
    val from = listOfNotNull(message.sender?.let { Party(PartyRole.FROM, it) })
    val asStored =
        StoredMessage(
            ref = MessageRef(MessageKind.SMS, 0),
            box = MessageBox.INBOX,
            parties = from,
            body = "",
            dateMs = message.arrivedAtMs,
            dateSentMs = message.sentAtMs,
            isRead = false,
            subId = message.subId,
            threadId = null,
        )
    val country = message.subId?.let { state?.simCountries?.get(it) }
    return KeyMaker(parts.numberFormatter(), OwnNumbers()).chatKey(asStored, country)
}

/**
 * The chat of a stored picture message, by everyone in it, keyed as the inbox list keys it. It reads the own
 * numbers, so it is not for the steps of receiving.
 */
internal suspend fun wholeChat(
    message: StoredMessage?,
    parts: ReceiveParts,
    ownNumbers: suspend () -> OwnNumbers,
): Chat {
    val named = message?.takeIf { it.parties.isNotEmpty() }
    val own = named?.let { orNull { ownNumbers() } }
    if (named == null || own == null) return Chat(null)
    val key =
        receiving {
            val country =
                named.subId?.let {
                    parts
                        .alertStateFile()
                        .read()
                        ?.simCountries
                        ?.get(it)
                }
            KeyMaker(parts.numberFormatter(), own).chatKey(named, country)
        }
    return Chat(key)
}

private fun isRepeat(
    message: SavedMessage,
    parts: ReceiveParts,
): Boolean {
    val body = message.body
    if (body == null || message.kept == Kept.Nowhere) return false
    // No row has the id 0, so for a held message every row counts as another.
    val ref = (message.kept as? Kept.Row)?.ref ?: MessageRef(MessageKind.SMS, 0)
    val sms = NewSms(message.sender, body, message.arrivedAtMs, message.sentAtMs, message.subId)
    return parts.receiveStore().isRepeat(ref, sms)
}
