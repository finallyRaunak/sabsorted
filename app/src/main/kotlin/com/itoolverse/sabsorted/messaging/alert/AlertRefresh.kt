package com.itoolverse.sabsorted.messaging.alert

import android.app.Notification
import android.app.NotificationManager
import android.content.Context

/**
 * Posts a listed alert again as it is, without a sound. Android keeps the spinner of a typed answer until then,
 * and from Android 15 on also refuses to take such an alert down before that.
 */
class AlertRefresh(
    private val context: Context,
) {
    fun again(tag: String) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            val listed = manager.activeNotifications.firstOrNull { it.tag == tag } ?: return
            val again = Notification.Builder.recoverBuilder(context, listed.notification)
            manager.notify(listed.tag, listed.id, again.setOnlyAlertOnce(true).build())
        }
    }
}
