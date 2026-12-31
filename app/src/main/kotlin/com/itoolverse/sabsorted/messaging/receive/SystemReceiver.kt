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

/** [isSmsApp] is null where it was not said. */
internal class ToldBySystem(
    val action: String,
    val isSmsApp: Boolean?,
)

private val HEARD =
    setOf(
        Intent.ACTION_BOOT_COMPLETED,
        Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_TIME_CHANGED,
        Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED,
    )

/**
 * Null for anything but the four, which only Android can send. Any app can send the receiver an intent without an
 * action, and what is in it may not even be readable: it is not looked into.
 */
internal fun toldBySystem(
    action: String?,
    isSmsApp: () -> Boolean?,
): ToldBySystem? {
    if (action == null || action !in HEARD) return null
    val isChange = action == Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED
    return ToldBySystem(action, if (isChange) runCatching(isSmsApp).getOrNull() else null)
}

/** The phone has started, the app was updated, the SMS app changed or the time was set. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val extra = Telephony.Sms.Intents.EXTRA_IS_DEFAULT_SMS_APP
        val told =
            toldBySystem(intent.action) {
                if (intent.hasExtra(extra)) intent.getBooleanExtra(extra, false) else null
            } ?: return
        val source = context.applicationContext as? SystemSource ?: return
        val pending = goAsync()
        // A message can queue behind this broadcast: it is let go once the missed alerts are out.
        val isFinished = AtomicBoolean()
        val finish = { if (isFinished.compareAndSet(false, true)) pending.finish() }
        scope.finishing(finish) { source.systemEvents().on(told.action, told.isSmsApp, finish) }
    }
}
