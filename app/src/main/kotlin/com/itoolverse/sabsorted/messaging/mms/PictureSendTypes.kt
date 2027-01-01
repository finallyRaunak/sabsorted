// What sending a picture message takes and answers.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.send.ResultRecorder
import com.itoolverse.sabsorted.messaging.send.Sender
import com.itoolverse.sabsorted.messaging.send.SmsPort
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import kotlinx.coroutines.CoroutineDispatcher

/** The settings that sending a picture message reads. [limitKb] is the person's own, null for the network's. */
data class PictureChoices(
    val undoMs: Long = 0,
    val isGroupAsPicture: Boolean = true,
    val limitKb: Int? = null,
)

/** What became of a tap on Send, or of "Try again". */
sealed interface PictureStart {
    /** The undo time is running. */
    data class Waiting(
        val sendId: Long,
        val undoMs: Long,
    ) : PictureStart

    data class HandedOver(
        val sendId: Long,
    ) : PictureStart

    /** In the chat as "Not sent". */
    data class NotSent(
        val sendId: Long,
    ) : PictureStart

    /**
     * No picture message: an SMS to each of [recipients], by [Sender.fromBox], with what the tap took, of which
     * [tappedLeaves] is given back here. Nothing was done.
     */
    class UseSms(
        val recipients: List<String>,
        val tappedLeaves: Long,
    ) : PictureStart {
        override fun toString() = "UseSms(${recipients.size})"
    }

    data class Refused(
        val reason: PictureRefusal,
    ) : PictureStart

    /** The message is back in the box and the person is told. */
    data object GivenBack : PictureStart

    /** The draft holds text or files the box has not shown. Nothing is sent: show the draft first. */
    data object DraftChanged : PictureStart

    data object NoDraft : PictureStart

    data object NoRole : PictureStart

    /** Nothing could be saved or sent; the draft is as it was. */
    data object NotSaved : PictureStart
}

/** What sending picture messages is made from. [sender] lends its send lock and what it does with drafts. */
@Suppress("LongParameterList") // Each is one thing from outside.
class PictureSendParts(
    val databases: DatabaseAccess,
    val sender: Sender,
    val store: PictureSendStore,
    val files: SendFiles,
    val composer: PictureCompose,
    val port: SmsPort,
    val sendPort: PictureSendPort,
    val limits: CarrierLimits,
    val access: SmsAccess,
    val results: ResultRecorder,
    val choices: suspend () -> PictureChoices,
    /** This phone's numbers by SIM, null when they cannot be asked about. */
    val ownNumbers: suspend () -> Map<Int, String>?,
    val timer: UndoTimer,
    val formatter: NumberFormatter,
    val clock: () -> Long,
    val io: CoroutineDispatcher,
)
