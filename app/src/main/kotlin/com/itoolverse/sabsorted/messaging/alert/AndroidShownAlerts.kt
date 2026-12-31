package com.itoolverse.sabsorted.messaging.alert

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.itoolverse.sabsorted.parser.AlertChannel

private const val ID = 1
private const val CODE = "com.itoolverse.sabsorted.alert.CODE"
private const val LIST_DATE = "com.itoolverse.sabsorted.alert.LIST_DATE"
private const val STAMP = "com.itoolverse.sabsorted.alert.STAMP"
private const val HEARD = "com.itoolverse.sabsorted.alert.HEARD"

/** [ShownAlerts] over the phone's notifications. What the poster needs to know later rides along as extras. */
class AndroidShownAlerts(
    private val context: Context,
    private val builder: AlertBuilder<Notification>,
) : ShownAlerts {
    private val manager by lazy { context.getSystemService(NotificationManager::class.java) }

    override fun allowed(posting: Posting): Boolean {
        val channel = builder.channelOf(posting)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    // Below the default importance Android makes no sound, whatever sound the channel names.
    override fun sounds(channel: AlertChannel): Boolean {
        val made = manager.getNotificationChannel(builder.channelOf(channel)) ?: return false
        return manager.areNotificationsEnabled() &&
            made.importance >= NotificationManager.IMPORTANCE_DEFAULT &&
            made.sound != null
    }

    override fun post(posting: Posting) {
        val notification = builder.build(posting)
        notification.extras.putBoolean(CODE, posting.isCode)
        notification.extras.putLong(LIST_DATE, posting.listDateMs)
        notification.extras.putLong(STAMP, posting.stamp)
        notification.extras.putLong(HEARD, posting.heard)
        manager.notify(posting.tag, ID, notification)
    }

    override fun cancel(tag: String) = manager.cancel(tag, ID)

    override fun list(): List<Shown> =
        manager.activeNotifications.map {
            val extras = it.notification.extras
            Shown(
                // Android's header for a group of its own has another id, which differs between versions.
                tag = it.tag.takeIf { _ -> it.id == ID },
                group = it.notification.group,
                postedAt = it.postTime,
                isCode = extras.getBoolean(CODE),
                listDateMs = extras.getLong(LIST_DATE),
                stamp = extras.getLong(STAMP),
                heard = extras.getLong(HEARD),
            )
        }
}
