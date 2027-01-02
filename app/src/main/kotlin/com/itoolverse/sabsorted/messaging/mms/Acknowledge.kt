// Step 7: the server is told that the message was retrieved, only once it is stored.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.AckState
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.mms.pdu.writeNotifyResponse
import java.util.concurrent.TimeUnit

/** For a notice that named no expiry. */
private const val GIVE_UP_DAYS = 3L
private val GIVE_UP_AFTER_MS = TimeUnit.DAYS.toMillis(GIVE_UP_DAYS)

/** False when Android refused the call. What it said is dropped, and an Error is let through. */
@Suppress("TooGenericExceptionCaught", "SwallowedException")
internal inline fun asked(call: () -> Unit): Boolean =
    try {
        call()
        true
    } catch (e: Exception) {
        false
    }

internal fun answerFile(operationId: Long) = "a$operationId"

/**
 * An m-notifyresp-ind, as for a message fetched at once: no answer that puts the fetch off is ever sent, so
 * there is no later transaction to acknowledge. It names the notice's transaction id.
 */
internal class Acknowledge(
    private val parts: DownloadParts,
    private val records: DownloadRecords,
    /** Nothing can be sent in this run. */
    private val isOffline: () -> Boolean,
) {
    /** Sends what is due, or gives up once the notice has expired. The message is not touched. */
    suspend fun due(download: Download) {
        if (download.state != DownloadState.MMS_READY || download.row.ackState != AckState.DUE) return
        val now = parts.clock()
        val last = download.row.expiresAt ?: (download.operation.createdAt + GIVE_UP_AFTER_MS)
        when {
            now > last -> over(download, AckState.GIVEN_UP)
            !isOffline() && now >= (download.operation.nextTry(now) ?: now) -> send(download, now)
        }
    }

    private suspend fun send(
        download: Download,
        now: Long,
    ) {
        val name = answerFile(download.id)
        if (!parts.files.write(name, writeNotifyResponse(download.row.transactionId))) return
        val after =
            download.change(operation = {
                copy(attempts = attempts + 1, updatedAt = now, nextTryAt = now + nextDelayMs(this))
            })
        val saved = records.save(download, after) ?: return
        val address = MmsAddress(saved.id, saved.operation.attempts, isAnswer = true)
        // A call that throws is tried again as one that did not go.
        asked { parts.port.send(name, saved.row.contentLocation, saved.row.simSubId, address) }
    }

    /** One that did not go is left as it is, to be sent again. */
    suspend fun result(
        download: Download,
        isSent: Boolean,
    ) {
        parts.port.release(answerFile(download.id))
        if (isSent && download.row.ackState == AckState.DUE) over(download, AckState.SENT)
    }

    private suspend fun over(
        download: Download,
        ackState: AckState,
    ) {
        parts.files.delete(answerFile(download.id))
        records.save(
            download,
            download.change(row = { copy(ackState = ackState) }, operation = {
                copy(state = OperationState.DONE, updatedAt = parts.clock(), nextTryAt = null)
            }),
        )
    }
}
