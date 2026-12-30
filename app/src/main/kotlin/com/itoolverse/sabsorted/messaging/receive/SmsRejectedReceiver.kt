package com.itoolverse.sabsorted.messaging.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import dagger.hilt.android.EntryPointAccessors
import java.util.concurrent.atomic.AtomicInteger

private const val RESULT = "result"
private const val NO_RESULT = -1

/** Android refused a message before any app saw it, and says why (RECV-5). There is no text. */
class SmsRejectedReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext
        val alerts = { EntryPointAccessors.fromApplication(app, ReceiveEntryPoint::class.java).messageAlerts() }
        Refusals(alerts, Refusals.others).refused(intent.action, intent.getIntExtra(RESULT, NO_RESULT))
    }
}

/** Lack of space is told to the person. Any other reason adds one to [others] and nothing else. */
class Refusals(
    private val alerts: () -> MessageAlerts,
    private val others: AtomicInteger,
) {
    fun refused(
        action: String?,
        result: Int,
    ) {
        if (action != Telephony.Sms.Intents.SMS_REJECTED_ACTION) return
        if (result == Telephony.Sms.Intents.RESULT_SMS_OUT_OF_MEMORY) {
            receiving { alerts().problem(AlertKey.Problem(ProblemKind.STORAGE_REFUSED), null) }
        } else {
            others.incrementAndGet()
        }
    }

    companion object {
        /** Refusals for other reasons since this process started. */
        val others = AtomicInteger()
    }
}
