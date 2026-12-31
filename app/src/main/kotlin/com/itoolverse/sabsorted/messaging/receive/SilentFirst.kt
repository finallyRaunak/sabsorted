// Whether the mark of an alerted message shows that it was heard (DATA-16).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.parser.AlertChannel

/**
 * True where the first alert of this message may have made no sound: its sender or chat is quiet now, a channel it
 * may have gone to has no sound, or the quick check did not answer when it arrived. In doubt, true: a code that
 * sounds twice is better than one never heard.
 */
internal fun ReceiveParts.mayHaveBeenSilent(
    message: SavedMessage,
    chatKey: String?,
): Boolean =
    receiving {
        val state = alertStateFile().read()
        val sender = state?.senderKeyOf(message.sender, message.subId, numberFormatter())
        val isQuietNow =
            state != null &&
                (
                    sender in state.muted || chatKey in state.mutedGroups ||
                        (sender in state.spam && sender !in state.trusted)
                )
        val alerting = messageAlerts()
        // The codes channel, and the one of an alert whose check gave no answer.
        val isHeardThere = listOf(AlertChannel.CODES, AlertChannel.OTHER).all(alerting::isSounding)
        isQuietNow || !isHeardThere || alertFloor().isUnchecked(message.arrivedAtMs)
    } != false

/** The quick check takes it for a code, and it can only have been alerted as one, with its sound. */
internal fun ReceiveParts.wasHeardAsCode(
    message: SavedMessage,
    checks: BoundedCheck,
): Boolean {
    val judged = judge(message, this, checks)
    return judged.codes?.isProtected == true && !mayHaveBeenSilent(message, judged.chatKey)
}
