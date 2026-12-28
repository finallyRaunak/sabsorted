// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.itoolverse.sabsorted.lab.labFlags
import com.itoolverse.sabsorted.lab.labLog
import java.io.File

internal const val ACTION_FETCHED = "com.itoolverse.sabsorted.lab.mms.FETCHED"
internal const val ACTION_SENT = "com.itoolverse.sabsorted.lab.mms.SENT"
internal const val ACTION_ACKNOWLEDGED = "com.itoolverse.sabsorted.lab.mms.ACKNOWLEDGED"

/** Android's MMS service runs in this package, and writes and reads our files. */
private const val PHONE_PACKAGE = "com.android.phone"

internal fun pictureDirectory(context: Context) = File(context.filesDir, "lab/pictures")

/** A content address for [file], with [flags] granted to Android's MMS service. */
internal fun shared(
    context: Context,
    file: File,
    flags: Int,
): Uri {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".lab.files", file)
    // Android also grants this itself when it takes the request.
    runCatching { context.grantUriPermission(PHONE_PACKAGE, uri, flags) }
    return uri
}

/** Ends every grant on [file]. */
internal fun revoke(
    context: Context,
    file: File,
) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".lab.files", file)
        context.revokeUriPermission(uri, flags)
    }
}

/** An explicit intent back to the receiver of notices, which is ours alone to send it. */
internal fun answer(
    context: Context,
    action: String,
    address: String,
): PendingIntent {
    val intent = Intent(context, LabWapPushReceiver::class.java).setAction(action).setData(address.toUri())
    // Mutable, so that Android can add the HTTP status.
    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    return PendingIntent.getBroadcast(context, 0, intent, mutable)
}

internal fun mmsManager(
    context: Context,
    subId: Int,
): SmsManager =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(SmsManager::class.java)
        if (subId < 0) manager else manager.createForSubscriptionId(subId)
    } else {
        @Suppress("DEPRECATION")
        if (subId < 0) SmsManager.getDefault() else SmsManager.getSmsManagerForSubscriptionId(subId)
    }

internal class AndroidPictureTransport(
    private val app: Context,
) : PictureTransport {
    override fun download(
        noticeId: Long,
        attempt: Int,
        url: String,
        file: File,
        subId: Int,
    ) {
        val uri = shared(app, file, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val done = answer(app, ACTION_FETCHED, "lab-mms:fetch/$noticeId/$attempt")
        mmsManager(app, subId).downloadMultimediaMessage(app, url, uri, null, done)
    }

    override fun acknowledge(
        noticeId: Long,
        url: String,
        message: ByteArray,
        subId: Int,
    ) {
        val file = File(pictureDirectory(app).apply { mkdirs() }, "ack-$noticeId.pdu")
        file.writeBytes(message)
        val uri = shared(app, file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val done = answer(app, ACTION_ACKNOWLEDGED, "lab-mms:ack/$noticeId")
        // To where the message was fetched from, as carriers that ask for it have it (NotifyWapMMSC).
        mmsManager(app, subId).sendMultimediaMessage(app, uri, url, null, done)
    }

    override fun release(file: File) = revoke(app, file)
}

internal fun pictureMessages(context: Context): PictureMessages {
    val app = context.applicationContext
    return PictureMessages(
        store = AndroidMmsStore(app),
        directory = pictureDirectory(app),
        alerts = AndroidPictureAlerts(app),
        transport = AndroidPictureTransport(app),
        flags = labFlags(app),
        log = labLog(app),
        now = ::nowSeconds,
    )
}
