// What Android and the network's server say of a picture message that was given to them, as the code that is
// stored. Only what surely never went is a definite failure.

package com.itoolverse.sabsorted.messaging.mms

import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsManager
import com.itoolverse.sabsorted.messaging.mms.pdu.readSendStatus
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.PICTURE_SERVER
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.SendingSource
import com.itoolverse.sabsorted.messaging.send.finishing
import com.itoolverse.sabsorted.messaging.send.toResultAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/*
 * The codes of SmsManager that Android's MMS service gives before it has connected anywhere: configuration
 * error, no data network, no such SIM, SIM not active, data off, MMS off for the network. Every other code can
 * end a request that had already made one attempt over HTTP, as the service tries up to three times.
 */
@SuppressLint("InlinedApi") // Numbers, copied in when compiled; an older Android gives none that it lacks.
private val NEVER_WENT =
    setOf(
        SmsManager.MMS_ERROR_CONFIGURATION_ERROR,
        SmsManager.MMS_ERROR_NO_DATA_NETWORK,
        SmsManager.MMS_ERROR_INVALID_SUBSCRIPTION_ID,
        SmsManager.MMS_ERROR_INACTIVE_SUBSCRIPTION,
        SmsManager.MMS_ERROR_DATA_DISABLED,
        SmsManager.MMS_ERROR_MMS_DISABLED_BY_CARRIER,
    )

private const val SERVER_OK = 0x80
private const val SERVICE_DENIED = 0x82
private const val FORMAT_CORRUPT = 0x83
private const val ADDRESS_UNRESOLVED = 0x84
private const val CONTENT_NOT_ACCEPTED = 0x87
private const val UNSUPPORTED = 0x88
private const val FIRST_PERMANENT = 0xE0

private val REFUSED = setOf(SERVICE_DENIED, FORMAT_CORRUPT, ADDRESS_UNRESOLVED, CONTENT_NOT_ACCEPTED, UNSUPPORTED)

/**
 * The code to store for a picture message. [androidCode] is what Android answered with, [answer] the server's own
 * answer, which Android hands on when the server gave one: success over HTTP alone does not say it took it.
 */
internal fun pictureResult(
    androidCode: Int,
    answer: ByteArray?,
): Int {
    if (androidCode != Activity.RESULT_OK) {
        val base = if (androidCode in NEVER_WENT) PICTURE_FAILED else PICTURE_UNCLEAR
        return base - androidCode.coerceIn(0, PICTURE_SERVER - 1)
    }
    val status = answer?.let(::readSendStatus)
    return when {
        status == SERVER_OK -> RESULT_ACCEPTED
        status != null && (status in REFUSED || status >= FIRST_PERMANENT) -> PICTURE_FAILED - PICTURE_SERVER
        else -> PICTURE_UNCLEAR - PICTURE_SERVER
    }
}

/** SmsManager.EXTRA_MMS_DATA: the server's answer. */
private const val EXTRA_ANSWER = "android.telephony.extra.MMS_DATA"

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** What became of a picture message. An address that is not ours is ignored. */
class PictureResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val source = context.applicationContext as? SendingSource ?: return
        val address = intent.dataString.toResultAddress() ?: return
        val androidCode = resultCode
        val code = pictureResult(androidCode, intent.getByteArrayExtra(EXTRA_ANSWER))
        val pending = goAsync()
        scope.finishing(pending::finish) { source.sending().result(address, code, androidCode) }
    }
}
