package com.itoolverse.sabsorted.messaging.send

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.SmsMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// A receiver has ten seconds.
private const val WORK_LIMIT_MS = 9_000L
private const val UNREADABLE = -1

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** The application gives the receiver what takes its results. */
interface SendingSource {
    fun sending(): Sending
}

/** What became of one part of a sent message. An address that is not ours is ignored. */
class SendResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val source = context.applicationContext as? SendingSource ?: return
        val address = intent.dataString.toResultAddress() ?: return
        val code = resultCode
        val error = if (intent.hasExtra("errorCode")) intent.getIntExtra("errorCode", 0) else null
        val status =
            if (address.isDelivery) {
                statusOf(intent.getByteArrayExtra("pdu"), intent.getStringExtra("format"), ::reportStatus)
            } else {
                UNREADABLE
            }
        val pending = goAsync()
        scope.finishing(pending::finish) { source.sending().take(address, code, error, status) }
    }
}

internal suspend fun Sending.take(
    address: ResultAddress,
    code: Int,
    error: Int?,
    status: Int,
) = if (address.isDelivery) delivery(address, status) else result(address, code, error)

/** The status of a report, negative when [read] gives none or throws. */
internal fun statusOf(
    pdu: ByteArray?,
    format: String?,
    read: (ByteArray, String?) -> Int?,
): Int = pdu?.let { runCatching { read(it, format) }.getOrNull() } ?: UNREADABLE

// Anything but a report has a status of 0, which would read as delivered.
private fun reportStatus(
    pdu: ByteArray,
    format: String?,
): Int? = SmsMessage.createFromPdu(pdu, format)?.takeIf { it.isStatusReportMessage }?.status

/**
 * Runs [work] and calls [finish] when it ends, at the latest after the time a receiver has. The limit ends the
 * waiting alone: a result that is not stored is lost, and the message would then look as if it may not have gone.
 * What [work] throws is not caught: it goes to the handler of the scope, and without one to the app's own error
 * handler. Returns the work.
 */
internal fun CoroutineScope.finishing(
    finish: () -> Unit,
    work: suspend () -> Unit,
): Job {
    val running = launch { work() }
    launch {
        try {
            withTimeoutOrNull(WORK_LIMIT_MS) { running.join() }
        } finally {
            finish()
        }
    }
    return running
}
