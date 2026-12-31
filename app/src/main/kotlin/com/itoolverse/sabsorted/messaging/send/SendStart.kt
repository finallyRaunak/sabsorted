package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.settings.NewChatSim

/** What became of a tap on Send. */
sealed interface SendStart {
    /** The undo time is running. */
    data class Waiting(
        val sendIds: List<Long>,
        val undoMs: Long,
    ) : SendStart

    /**
     * Given to Android. When [isAllHandedOver] is false the person is told: each of the others says "Not sent"
     * in the chat.
     */
    data class HandedOver(
        val sendIds: List<Long>,
        val isAllHandedOver: Boolean,
    ) : SendStart

    /** In the chat as "Not sent". */
    data class NotSent(
        val sendIds: List<Long>,
    ) : SendStart

    /**
     * The text is back in the box and the person is told: Android's store refused it, it could not be saved, or
     * the app was left before the undo time began.
     */
    data object GivenBack : SendStart

    /** The draft holds text the box has not shown, from elsewhere. Nothing is sent: show the draft first. */
    data object DraftChanged : SendStart

    /** The box holds nothing to send, as after a second tap. */
    data object NoDraft : SendStart

    /** The draft holds a picture or a file, which these steps do not send. It is left as it is. */
    data object HasAttachments : SendStart

    /** The app is not the SMS app, or has no permission. The draft is left as it is. */
    data object NoRole : SendStart

    /** Nothing could be saved or sent; the draft is as it was. */
    data object NotSaved : SendStart
}

/** The settings that sending reads. */
data class SendChoices(
    val undoMs: Long = 0,
    val deliveryReports: Boolean = false,
    val newChatSim: NewChatSim = NewChatSim.PHONE_DEFAULT,
)

/** Calls [work] after [delayMs], while the process lives and no longer. */
fun interface UndoTimer {
    fun start(
        delayMs: Long,
        work: suspend () -> Unit,
    )
}
