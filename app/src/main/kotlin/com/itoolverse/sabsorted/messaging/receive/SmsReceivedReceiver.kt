package com.itoolverse.sabsorted.messaging.receive

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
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
        SecondChance(entry, receiver) { app.holdsSmsRole() }.announced(incomingSms(intent), hand)
    }
}

/** As [isRoleHeld] takes it. */
internal fun Context.holdsSmsRole(): Boolean =
    isRoleHeld { smsRoleOf(Build.VERSION.SDK_INT, packageName, { smsRole() }, { smsApp() }) }

/** False only for a clear no: no answer is taken as yes, so that nothing is lost. */
internal fun isRoleHeld(answer: () -> Boolean?): Boolean = runCatching(answer).getOrNull() != false

/**
 * Null when it is not known. From Android 10 on only the role tells: the name of the SMS app is looked up with this
 * app's own eyes, and since Android 11 they do not see other apps. A message that the other app has saved would
 * then be saved again.
 */
internal fun smsRoleOf(
    sdk: Int,
    own: String,
    role: () -> Boolean?,
    named: () -> String?,
): Boolean? = if (sdk >= Build.VERSION_CODES.Q) role() else named()?.let { it == own }

private fun Context.smsRole(): Boolean? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS)
    } else {
        null
    }

private fun Context.smsApp(): String? = Telephony.Sms.getDefaultSmsPackage(this)
