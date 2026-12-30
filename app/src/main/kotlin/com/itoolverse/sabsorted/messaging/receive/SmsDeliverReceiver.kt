package com.itoolverse.sabsorted.messaging.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import android.telephony.SmsMessage
import android.telephony.SubscriptionManager
import com.itoolverse.sabsorted.messaging.hand.InHand
import dagger.hilt.android.EntryPointAccessors

private const val PDUS = "pdus"
private const val FORMAT = "format"
private const val OLD_SUBSCRIPTION = "subscription"
private const val NO_SUBSCRIPTION = -1

/**
 * All that may be asked for before a received message is safe and alerted. None of it opens a database. It is
 * made a Hilt entry point together with what provides these.
 */
interface ReceiveEntryPoint : ReceiveParts {
    fun inHand(): InHand
}

/** Asked for only once the alert is posted. A Hilt entry point as above. */
interface AfterReceiveEntryPoint {
    fun afterReceive(): AfterReceive
}

/** An SMS delivered to the SMS app. All the work is in [Receiver], on this thread. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, ReceiveEntryPoint::class.java)
        val hand = entry.inHand().take()
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) {
            hand.release()
            return
        }
        val after = { EntryPointAccessors.fromApplication(app, AfterReceiveEntryPoint::class.java).afterReceive() }
        Receiver(entry, AndroidPduReader, after, SystemClock::elapsedRealtime).deliver(incomingSms(intent), hand)
    }
}

// Android offers no other way to read these on every version.
@Suppress("DEPRECATION")
internal fun incomingSms(intent: Intent): IncomingSms = incomingSmsOf { intent.extras?.get(it) }

/** Never throws: what cannot be read is left out, and the receiver then says that a message could not be read. */
internal fun incomingSmsOf(extra: (String) -> Any?): IncomingSms {
    val pdus = runCatching { extra(PDUS) as? Array<*> }.getOrNull()
    // The documentation calls the older one a long, so either size of number is taken.
    val subId =
        runCatching {
            listOf(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, OLD_SUBSCRIPTION)
                .firstNotNullOfOrNull { (extra(it) as? Number)?.toInt() }
        }.getOrNull()
    return IncomingSms(
        // An empty one stands for a part that was not there, so that the message is known to lack it.
        pdus = pdus?.map { it as? ByteArray ?: ByteArray(0) }.orEmpty(),
        format = runCatching { extra(FORMAT) as? String }.getOrNull(),
        subId = subId?.takeIf { it != NO_SUBSCRIPTION },
    )
}

internal val AndroidPduReader =
    PduReader { pdu, format ->
        SmsMessage.createFromPdu(pdu, format)?.let { message ->
            message.displayMessageBody?.let { SmsPart(message.displayOriginatingAddress, it, message.timestampMillis) }
        }
    }
