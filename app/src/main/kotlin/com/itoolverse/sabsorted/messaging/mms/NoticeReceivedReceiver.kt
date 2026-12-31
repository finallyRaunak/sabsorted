package com.itoolverse.sabsorted.messaging.mms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import com.itoolverse.sabsorted.messaging.receive.AfterReceiveEntryPoint
import com.itoolverse.sabsorted.messaging.receive.AndroidPduReader
import com.itoolverse.sabsorted.messaging.receive.Receiver
import com.itoolverse.sabsorted.messaging.receive.holdsSmsRole
import com.itoolverse.sabsorted.messaging.receive.incomingSms
import com.itoolverse.sabsorted.messaging.receive.receiving
import dagger.hilt.android.EntryPointAccessors

/**
 * The announcement of a push message to every app, after the one to the SMS app. All the work is in
 * [NoticeSecondChance], on this thread.
 */
class NoticeReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, NoticeEntryPoint::class.java)
        val hand = entry.inHand().take()
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION) {
            hand.release()
            return
        }
        // As the delivery reads it, so that both know it for the same.
        val bytes = receiving { intent.getByteArrayExtra(PUSH_DATA) } ?: ByteArray(0)
        val after = { EntryPointAccessors.fromApplication(app, AfterReceiveEntryPoint::class.java).afterReceive() }
        val receiver = Receiver(entry, AndroidPduReader, after, SystemClock::elapsedRealtime)
        NoticeSecondChance(receiver, { Notices(entry::pictureStore, entry::heldFiles) }) { app.holdsSmsRole() }
            .announced(bytes, incomingSms(intent).subId, hand)
    }
}
