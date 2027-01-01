// The alerts of a fetched message: it takes the place of the notice's, and a code in it is heard once.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.WaitingNotice
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.receive.Heard
import com.itoolverse.sabsorted.messaging.receive.Judged
import com.itoolverse.sabsorted.messaging.receive.Kept
import com.itoolverse.sabsorted.messaging.receive.SavedMessage
import com.itoolverse.sabsorted.messaging.receive.judge
import com.itoolverse.sabsorted.messaging.receive.wholeChat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** How long the poster is waited for to tell whether an alert shows. */
private const val CONFIRM_LIMIT_MS = 3_000L

/** What an alert says of a fetched message. */
internal class Told(
    val sender: String?,
    val body: String?,
    val subId: Int?,
    val dateMs: Long,
    val sentAtMs: Long?,
    /** The message with everyone in it, for the chat its alert belongs to. */
    val whole: StoredMessage? = null,
) {
    override fun toString() = "Told(content hidden)"
}

internal class DownloadAlerts(
    private val parts: DownloadParts,
) {
    private val alerts get() = parts.receiving.messageAlerts()

    private fun keyOf(notice: WaitingNotice) = AlertKey.Row(MessageRef(MessageKind.MMS, notice.id), notice.dateMs)

    private suspend fun judged(
        ref: MessageRef,
        told: Told,
    ): Judged {
        val chat = told.whole?.let { wholeChat(it, parts.receiving, parts.ownNumbers) }
        val saved =
            SavedMessage(
                Kept.Row(ref),
                told.sender,
                told.body,
                told.subId,
                told.dateMs,
                null,
                AlertContent.TEXT,
                chat,
            )
        return judge(saved, parts.receiving, parts.checks)
    }

    /**
     * Whether the alert of the notice made a sound, as noted when it was posted: today's rules may say otherwise.
     * Where nothing was noted, as after a restart, it did not: a code heard twice is better than one never heard.
     */
    private fun didSound(notice: WaitingNotice): Boolean {
        val heard = parts.heard(keyOf(notice))
        return heard == Heard.SOUNDED || heard == Heard.ON_CODES
    }

    /** A code that nothing has sounded for yet, from a sender who is not blocked. */
    private fun needsSound(
        judged: Judged,
        notice: WaitingNotice,
        download: Download,
    ) = !download.row.codeAlerted &&
        judged.codes?.isProtected == true &&
        judged.way == AlertWay.SOUND &&
        !didSound(notice)

    /**
     * The message could not be stored: a code in it is told under the notice's tag. True when it has now
     * sounded.
     */
    suspend fun unsaved(
        download: Download,
        notice: WaitingNotice,
        told: Told,
    ): Boolean {
        val judged = judged(keyOf(notice).ref, told)
        if (download.row.codeAlerted || judged.codes?.isProtected != true) return false
        return if (needsSound(judged, notice, download)) {
            val alert = alertOf(keyOf(notice), told, judged, AlertWay.SOUND)
            isShown(confirmed { alerts.post(alert, it) })
        } else {
            alerts.update(alertOf(keyOf(notice), told, judged, AlertWay.SILENT))
            false
        }
    }

    /**
     * The message is in the inbox at [ref]: its alert takes the place of the notice's. Silent, unless a code has
     * not sounded, or nothing was ever said of the notice. A notice alert that was dismissed stays dismissed.
     * True when a code has now sounded.
     */
    @Suppress("CyclomaticComplexMethod") // One rule for each way the notice can have been told.
    suspend fun stored(
        download: Download,
        notice: WaitingNotice?,
        ref: MessageRef,
        told: Told,
    ): Boolean {
        val isUnseen = !parts.pictures.isSeen(ref.id)
        val old = notice?.let(::keyOf)
        val isShowing = old != null && alerts.isShowing(old)
        val judged = judged(ref, told)
        val isCode = notice != null && needsSound(judged, notice, download)
        val newKey = AlertKey.Row(ref, told.dateMs)
        val hasSounded = isCode && wasTold(newKey, notice, isUnseen)
        // Nothing more to say: it sounded and no alert of the notice is left to replace, or that one was
        // dismissed.
        val isDone = if (hasSounded) !isShowing || alerts.isShowing(newKey) else !isCode && !isShowing && !isUnseen
        if (isDone) {
            // The process may have ended between the new alert and the removal of the old.
            if (hasSounded) old?.let(alerts::remove)
            return hasSounded
        }
        val way =
            when {
                judged.way == AlertWay.HOLD_BACK -> AlertWay.HOLD_BACK
                hasSounded -> AlertWay.SILENT
                isCode -> AlertWay.SOUND
                isShowing || notice?.isSeen == true -> AlertWay.SILENT
                else -> judged.way
            }
        val alert = alertOf(newKey, told, judged, way)
        val end = confirmed { if (old == null) alerts.post(alert, it) else alerts.replace(old, alert, it) }
        return hasSounded || (isCode && isShown(end))
    }

    // It sounded and the process ended before that was written: the message's alert is up, or it is marked seen
    // though the notice never was.
    private fun wasTold(
        key: AlertKey,
        notice: WaitingNotice?,
        isUnseen: Boolean,
    ) = alerts.isShowing(key) || (!isUnseen && notice?.isSeen == false)

    private fun isShown(end: AlertEnd?) = end == AlertEnd.SHOWING || end == AlertEnd.COUNTED

    private suspend fun confirmed(post: ((AlertEnd) -> Unit) -> Unit): AlertEnd? {
        val end = CompletableDeferred<AlertEnd>()
        post { end.complete(it) }
        return withTimeoutOrNull(CONFIRM_LIMIT_MS) { end.await() }
    }

    private fun alertOf(
        key: AlertKey,
        told: Told,
        judged: Judged,
        way: AlertWay,
    ) = NewAlert(
        key = key,
        chatKey = judged.chatKey,
        sender = told.sender,
        body = told.body,
        codes = judged.codes,
        channel = judged.channel,
        way = way,
        listDateMs = listDateOf(told.dateMs, told.sentAtMs),
        receivedElapsedMs = null,
        subId = told.subId,
        content = AlertContent.TEXT,
    )
}
