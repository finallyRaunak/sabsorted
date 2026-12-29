// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.labDirectory
import com.itoolverse.sabsorted.lab.labLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class LabChannel(
    val id: String,
    val label: Int,
    val importance: Int,
) {
    CODES("lab_codes", R.string.lab_receive_channel_codes, NotificationManager.IMPORTANCE_HIGH),
    OTHER("lab_other", R.string.lab_receive_channel_other, NotificationManager.IMPORTANCE_DEFAULT),
    LAST_COPY("lab_last_copy", R.string.lab_receive_channel_last_copy, NotificationManager.IMPORTANCE_HIGH),
}

/** Each answers true only when the alert is showing. */
interface LabAlerts {
    /** A later post under the same [tag] replaces the alert without a second sound. */
    fun post(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
    ): Boolean

    /**
     * For a message just received: a code here counts as the newest, whatever its time says, while
     * one given to [post] is a message found later and is placed by its arrival time.
     *
     * Like [post], but it need not wait. [settled] runs exactly once, with whether the alert is
     * showing, also when posting or confirming threw; it may run later and on another thread.
     */
    fun postLater(
        tag: String,
        sender: String,
        text: String,
        channel: LabChannel,
        settled: (Boolean) -> Unit,
    ) {
        var shown = false
        try {
            shown = post(tag, sender, text, channel)
        } finally {
            settled(shown)
        }
    }

    /** True when [post] answered for [tag] with a place in the summary and no alert of its own. */
    fun onlyCounted(tag: String): Boolean = false

    /** One alert for many messages, named by their alert tags. */
    fun summary(keys: List<String>): Boolean

    /** The only copy of a message, one numbered alert for each piece. */
    fun lastCopy(
        key: Long,
        sender: String,
        pieces: List<String>,
    ): Boolean

    /** Takes down the [pieces] alerts of the last copy under [key], and no other. */
    fun removeLastCopy(
        key: Long,
        pieces: Int,
    )
}

/** What the alerts tell the receive path about themselves. Tags hold ids and times only. */
interface AlertEvents {
    /** These alerts gave way and nothing shows for their messages. */
    fun uncovered(tags: List<String>) {}

    /** The alert [tag] was not listed within its first wait; [gaveWay] gave way because of that. */
    fun late(
        tag: String,
        gaveWay: List<String>,
    ) {}

    companion object {
        val NONE = object : AlertEvents {}
    }
}

/** The messages of [tags] are unseen, or unalerted, again: recovery finds them. */
internal fun uncover(
    tags: List<String>,
    store: SmsStore,
    places: List<HoldPlace>,
) {
    tags.forEach { tag ->
        val number = numberOf(tag)
        if (tag.startsWith("SMS:")) survive { store.markUnseen(number, arrivalOf(tag)) }
        if (tag.startsWith("HELD:")) {
            survive { store.markUnseenArrived(number) }
            places.forEach { place ->
                survive { place.complete().filter { it.sms.arrivedAt == number }.forEach(place::markUnalerted) }
            }
        }
    }
}

// The row's id, or the arrival time of a held message or a last copy; 0 for the summary.
private fun numberOf(tag: String) = tag.split(':').getOrNull(1)?.toLongOrNull() ?: 0

// The arrival time in a row's tag.
private fun arrivalOf(tag: String) = tag.split(':').getOrNull(2)?.toLongOrNull() ?: 0

private class LabAlertEvents(
    private val context: Context,
) : AlertEvents {
    override fun uncovered(tags: List<String>) {
        val directory = labDirectory(context)
        val places = listOf(HeldFiles(File(directory, "incoming_hold")), ReserveFile(File(directory, "reserve")))
        uncover(tags, AndroidSmsStore(context), places)
    }

    override fun late(
        tag: String,
        gaveWay: List<String>,
    ) {
        val log = labLog(context)
        log.note(LabStep.LISTED_LATE, numberOf(tag), gaveWay.size.toLong())
        gaveWay.forEach { log.note(LabStep.GAVE_WAY, numberOf(it), numberOf(tag)) }
    }
}

/** The port to Android's notifications, plus the app's words for its own alerts. */
class AndroidNotifications(
    context: Context,
) : NotificationPort,
    AlertTexts {
    private val context = context.applicationContext
    private val manager by lazy { this.context.getSystemService(NotificationManager::class.java) }

    override fun allowed(channel: LabChannel): Boolean {
        manager.createNotificationChannel(
            NotificationChannel(channel.id, context.getString(channel.label), channel.importance),
        )
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(channel.id).importance != NotificationManager.IMPORTANCE_NONE
    }

    // The summary Android makes for a group of its own is not one of ours.
    override fun showing(): List<Shown> =
        manager.activeNotifications
            .filter { it.id != GROUP_HEADER_ID && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            .map { shown ->
                Shown(
                    tag = shown.tag.orEmpty(),
                    id = shown.id,
                    channel = LabChannel.entries.firstOrNull { it.id == shown.notification.channelId },
                    postedAt = shown.postTime,
                    number = shown.notification.number,
                )
            }

    override fun notify(alert: Outgoing) {
        // A last copy is never on the lock screen.
        val visibility =
            if (alert.channel == LabChannel.LAST_COPY) {
                Notification.VISIBILITY_SECRET
            } else {
                Notification.VISIBILITY_PRIVATE
            }
        val notification =
            Notification
                .Builder(context, alert.channel.id)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(alert.title)
                .setContentText(alert.text)
                .setStyle(Notification.BigTextStyle().bigText(alert.text))
                .setOnlyAlertOnce(true)
                .setNumber(alert.number)
                .setVisibility(visibility)
                .build()
        manager.notify(alert.tag, alert.id, notification)
    }

    override fun cancel(
        tag: String,
        id: Int,
    ) = manager.cancel(tag, id)

    override val summaryTitle: String get() = context.getString(R.string.lab_app_label)

    override fun summary(count: Int): String =
        context.resources.getQuantityString(R.plurals.lab_receive_summary, count, count)

    override fun lastCopyTitle(
        piece: Int,
        of: Int,
        sender: String,
    ): String = context.getString(R.string.lab_receive_last_copy_title, piece, of, sender)
}

internal fun labAlerts(
    context: Context,
    protect: Boolean = true,
): LabAlerts {
    val notifications = AndroidNotifications(context)
    val summaries = SummaryList(File(labDirectory(context), "summary"))
    return CheckedAlerts(
        notifications,
        notifications,
        summaries,
        protect,
        background = { confirming.execute(it) },
        pending = unconfirmed,
        limit = alertLimit(Build.VERSION.SDK_INT),
        events = LabAlertEvents(context.applicationContext),
    )
}

// One thread, so that confirmations keep their order.
private val confirming = Executors.newSingleThreadExecutor()
private val unconfirmed: MutableSet<String> = ConcurrentHashMap.newKeySet()

/** Waits until what was posted so far has been confirmed. */
internal fun awaitConfirmations() {
    confirming.submit {}.get()
}
