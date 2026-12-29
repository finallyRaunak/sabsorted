// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.mms

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.itoolverse.sabsorted.R

/** What the steps ask of the alerts. The receive lane's alerts can stand behind it later. */
interface PictureAlerts {
    fun waiting(
        noticeId: Long,
        dateSeconds: Long,
    )

    fun received(
        messageId: Long,
        dateSeconds: Long,
    )

    fun unreadable()

    fun remove(
        noticeId: Long,
        dateSeconds: Long,
    )
}

private const val CHANNEL = "lab_mms"
private const val NOTIFICATION = 1

/** Plain notifications that say nothing of the message. The tag is kind, id and time. */
internal class AndroidPictureAlerts(
    context: Context,
) : PictureAlerts {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(NotificationManager::class.java)

    override fun waiting(
        noticeId: Long,
        dateSeconds: Long,
    ) = post(tag(noticeId, dateSeconds), R.string.lab_mms_waiting)

    override fun received(
        messageId: Long,
        dateSeconds: Long,
    ) = post(tag(messageId, dateSeconds), R.string.lab_mms_received)

    override fun unreadable() = post("mms:unreadable", R.string.lab_mms_unreadable)

    override fun remove(
        noticeId: Long,
        dateSeconds: Long,
    ) = manager.cancel(tag(noticeId, dateSeconds), NOTIFICATION)

    private fun tag(
        id: Long,
        dateSeconds: Long,
    ) = "mms:$id:$dateSeconds"

    // Without the permission nothing shows, and nothing is thrown.
    @SuppressLint("MissingPermission", "NotificationPermission")
    private fun post(
        tag: String,
        title: Int,
    ) {
        val name = context.getString(R.string.lab_mms_channel)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_DEFAULT))
        val alert =
            Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(context.getString(title))
                .setOnlyAlertOnce(true)
                .build()
        manager.notify(tag, NOTIFICATION, alert)
    }
}
