// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.nav

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.lab.LabCommand
import com.itoolverse.sabsorted.lab.LabLog

private const val CHANNEL = "lab_nav"

/**
 * `nav-alert` with `chat` and `message`: posts a made-up alert that holds the PendingIntent a real
 * alert would, so that a script can tap it after the process has ended.
 */
private object NavAlert : LabCommand {
    override val name = "nav-alert"

    override fun run(
        context: Context,
        args: Bundle,
        log: LabLog,
    ) {
        val chat = args.getInt("chat").toLong()
        val message = args.getInt("message").toLong()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            check(granted == PackageManager.PERMISSION_GRANTED)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val channel = context.getString(R.string.lab_nav_alert_channel)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, channel, NotificationManager.IMPORTANCE_DEFAULT))
        val alert =
            Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(context.getString(R.string.lab_nav_alert_title, chat, message))
                .setContentIntent(labNavPendingIntent(context, chat, message))
                .setAutoCancel(true)
                .build()
        manager.notify(CHANNEL, 0, alert)
    }
}

val navCommands: List<LabCommand> = listOf(NavAlert)
