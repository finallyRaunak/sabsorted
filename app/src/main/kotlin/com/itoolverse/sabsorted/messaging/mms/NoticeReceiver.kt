// A received notice: saved or held, then alerted as any received message is.

package com.itoolverse.sabsorted.messaging.mms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.hand.Hand
import com.itoolverse.sabsorted.messaging.receive.AfterReceiveEntryPoint
import com.itoolverse.sabsorted.messaging.receive.AndroidPduReader
import com.itoolverse.sabsorted.messaging.receive.IncomingSms
import com.itoolverse.sabsorted.messaging.receive.Kept
import com.itoolverse.sabsorted.messaging.receive.ReceiveEntryPoint
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.SavedMessage
import com.itoolverse.sabsorted.messaging.receive.incomingSms
import com.itoolverse.sabsorted.messaging.receive.receiving
import dagger.hilt.android.EntryPointAccessors

internal const val PUSH_DATA = "data"

/** As [ReceiveEntryPoint], with what a notice also needs. */
interface NoticeEntryPoint : ReceiveEntryPoint {
    fun pictureStore(): PictureStore
}

/** A push message delivered to the SMS app. All the work is done on this thread. */
class NoticeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, NoticeEntryPoint::class.java)
        val hand = entry.inHand().take()
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) {
            hand.release()
            return
        }
        // With nothing to read it is kept and alerted as a notice that cannot be read.
        val bytes = receiving { intent.getByteArrayExtra(PUSH_DATA) } ?: ByteArray(0)
        val after = { EntryPointAccessors.fromApplication(app, AfterReceiveEntryPoint::class.java).afterReceive() }
        val notices = { Notices(entry::pictureStore, entry::heldFiles) }
        Receiver(entry, AndroidPduReader, after, SystemClock::elapsedRealtime)
            .notice(notices, bytes, incomingSms(intent).subId, hand)
    }
}

/**
 * A delivery of a notice to the SMS app. It is remembered, for the second announcement of the same notice.
 * Releases [hand], as `Receiver.alert` does.
 */
internal fun Receiver.notice(
    notices: () -> NoticeReceive,
    bytes: ByteArray,
    subId: Int?,
    hand: Hand,
): NoticeEnd {
    val key = receiving { noticeKey(bytes, subId) }
    val (end, lastCopy) = keepNotice(notices, bytes, subId, hand, emptyList())
    if (key != null) {
        receiving {
            when (end) {
                is NoticeEnd.Saved, is NoticeEnd.Held, NoticeEnd.Repeat -> memory.deliveries.add(key)
                is NoticeEnd.NotKept -> memory.deliveries.lost(key, lastCopy)
                NoticeEnd.NotANotice -> Unit
            }
        }
    }
    return end
}

/** What this process knows a notice by: a hash of its bytes and SIM, as for an SMS no part of which can be read. */
internal fun Receiver.noticeKey(
    bytes: ByteArray,
    subId: Int?,
): String = memory.deliveries.keyOf(IncomingSms(listOf(bytes), null, subId), null)

/**
 * The steps of a received notice, up to what follows them, and the keys of a last copy. [replaces]: the last copy
 * an earlier try at it showed.
 */
internal fun Receiver.keepNotice(
    notices: () -> NoticeReceive,
    bytes: ByteArray,
    subId: Int?,
    hand: Hand,
    replaces: List<AlertKey.LastCopy>,
): Pair<NoticeEnd, List<AlertKey.LastCopy>> {
    val atMs = receiving { memory.arrivals.next() } ?: System.currentTimeMillis()
    lowerFloor(atMs)
    val end = receiving { notices().save(bytes, subId, atMs) } ?: NoticeEnd.NotKept(null, isReadable = false)
    val message = messageOf(end, subId, atMs)
    var lastCopy = emptyList<AlertKey.LastCopy>()
    if (message == null) {
        hand.release()
        // There may be work left from an ended process, whatever this push was.
        follow(null)
    } else {
        if (end is NoticeEnd.Saved) receiving { hand.savedAs(end.ref) }
        lastCopy = alert(message, hand, replaces)
    }
    return end to lastCopy
}

/** Null where there is nothing to alert. */
private fun messageOf(
    end: NoticeEnd,
    subId: Int?,
    arrivedAtMs: Long,
): SavedMessage? {
    fun message(
        kept: Kept,
        sender: String?,
        content: AlertContent,
        dateMs: Long = arrivedAtMs,
    ) = SavedMessage(kept, sender, body = null, subId, dateMs, sentAtMs = null, content)

    fun contentOf(isReadable: Boolean) =
        if (isReadable) AlertContent.PICTURE_WAITING else AlertContent.UNREADABLE_PICTURE

    return when (end) {
        is NoticeEnd.Saved -> {
            message(Kept.Row(end.ref), end.sender, AlertContent.PICTURE_WAITING, end.dateMs)
        }

        is NoticeEnd.Held -> {
            message(Kept.InFile(end.fileId), end.sender, contentOf(end.isReadable))
        }

        is NoticeEnd.NotKept -> {
            message(Kept.Nowhere, end.sender, AlertContent.NOT_KEPT_PICTURE)
        }

        NoticeEnd.Repeat, NoticeEnd.NotANotice -> {
            null
        }
    }
}
