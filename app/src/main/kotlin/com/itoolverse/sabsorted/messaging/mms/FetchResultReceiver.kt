package com.itoolverse.sabsorted.messaging.mms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.itoolverse.sabsorted.messaging.send.finishing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** What Android says of a fetch or of an answer to the server. An address that is not ours is ignored. */
class FetchResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val source = context.applicationContext as? DownloadSource ?: return
        val address = intent.dataString.toMmsAddress() ?: return
        val result =
            MmsResult(
                isSent = resultCode == Activity.RESULT_OK,
                httpStatus = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 0),
            )
        val pending = goAsync()
        scope.finishing(pending::finish) { source.downloads().result(address, result) }
    }
}
