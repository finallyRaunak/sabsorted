package com.itoolverse.sabsorted.messaging.receive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.messaging.send.finishing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.util.concurrent.atomic.AtomicBoolean

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** The application gives the receiver what these events ask of. */
interface SystemSource {
    fun systemEvents(): SystemEvents
}

/** The phone has started, the app was updated, the SMS app changed or the time was set. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val source = context.applicationContext as? SystemSource ?: return
        val action = intent.action
        val extra = Telephony.Sms.Intents.EXTRA_IS_DEFAULT_SMS_APP
        val isSmsApp = if (intent.hasExtra(extra)) intent.getBooleanExtra(extra, false) else null
        val pending = goAsync()
        // A message can queue behind this broadcast: it is let go once the missed alerts are out.
        val isFinished = AtomicBoolean()
        val finish = { if (isFinished.compareAndSet(false, true)) pending.finish() }
        scope.finishing(finish) { source.systemEvents().on(action, isSmsApp, finish) }
    }
}
