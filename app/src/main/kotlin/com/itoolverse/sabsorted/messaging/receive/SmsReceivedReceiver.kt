package com.itoolverse.sabsorted.messaging.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import dagger.hilt.android.EntryPointAccessors

/**
 * The announcement of an SMS to every app, after the one to the SMS app. All the work is in [SecondChance], on
 * this thread.
 */
class SmsReceivedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val entry = EntryPointAccessors.fromApplication(app, ReceiveEntryPoint::class.java)
        val hand = entry.inHand().take()
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) {
            hand.release()
            return
        }
        val after = { EntryPointAccessors.fromApplication(app, AfterReceiveEntryPoint::class.java).afterReceive() }
        val receiver = Receiver(entry, AndroidPduReader, after, SystemClock::elapsedRealtime)
        SecondChance(entry, receiver) {
            isRoleHeld(app.packageName) { Telephony.Sms.getDefaultSmsPackage(app) }
        }.announced(incomingSms(intent), hand)
    }
}

/** False only when another app is named as the SMS app: no answer is taken as yes, so that nothing is lost. */
internal fun isRoleHeld(
    own: String,
    defaultSmsApp: () -> String?,
): Boolean = runCatching { defaultSmsApp() }.getOrNull().let { it == null || it == own }
