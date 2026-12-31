package com.itoolverse.sabsorted.messaging.send

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import android.telephony.TelephonyManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

// Of the process: a service made anew takes its turn after the work of the one before.
private val turns = InTurn(CoroutineScope(SupervisorJob() + Dispatchers.IO))

/** The application gives the service what answers a call. */
interface QuickReplySource {
    fun quickReply(): QuickReply
}

/**
 * `RESPOND_VIA_MESSAGE`, which only an app with `SEND_RESPOND_VIA_MESSAGE` can send. A request that was not ended
 * when the process ended is given again, and [QuickReply] then sends nothing.
 */
class QuickReplyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val source = application as? QuickReplySource
        if (source == null || intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            // Ending this start ends the ones before it, so it waits for them.
            turns.run { stopSelf(startId) }
            return START_NOT_STICKY
        }
        val request = intent.outside()
        val cameMs = SystemClock.elapsedRealtime()
        turns.run {
            source.quickReply().handle(replyCall(request, isAgain = flags != 0, cameMs)) { stopSelf(startId) }
        }
        return START_REDELIVER_INTENT
    }
}
