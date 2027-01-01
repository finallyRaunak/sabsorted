// How a message is alerted (DATA-16, the snapshot rules).

package com.itoolverse.sabsorted.messaging.alert

/** The first rule that matches wins. Without a [state] everything that is not a repeat sounds. */
fun decide(
    state: AlertState?,
    senderKey: String?,
    chatKey: String?,
    isCode: Boolean,
    isRepeat: Boolean,
): AlertWay =
    when {
        isRepeat -> AlertWay.HOLD_BACK
        state == null -> AlertWay.SOUND
        senderKey in state.blocked -> AlertWay.HOLD_BACK
        isCode -> AlertWay.SOUND
        senderKey in state.spam && senderKey !in state.trusted -> AlertWay.SILENT
        senderKey in state.muted || chatKey in state.mutedGroups -> AlertWay.SILENT
        else -> AlertWay.SOUND
    }
