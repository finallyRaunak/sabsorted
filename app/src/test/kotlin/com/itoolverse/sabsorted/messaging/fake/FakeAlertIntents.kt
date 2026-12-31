// PendingIntents that can be told apart, with the taps they were made for.

package com.itoolverse.sabsorted.messaging.fake

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.itoolverse.sabsorted.messaging.alert.AlertIntents
import com.itoolverse.sabsorted.messaging.alert.AlertTap

class FakeAlertIntents(
    private val context: Context,
) : AlertIntents {
    private val made = mutableListOf<Pair<PendingIntent, AlertTap>>()
    var fails = false

    override fun of(tap: AlertTap): PendingIntent {
        check(!fails)
        val intent = Intent("made.up.${made.size}").setPackage(context.packageName)
        val pending = PendingIntent.getBroadcast(context, made.size, intent, PendingIntent.FLAG_IMMUTABLE)
        made.add(pending to tap)
        return pending
    }

    fun tapOf(pending: PendingIntent?): AlertTap? = made.firstOrNull { it.first == pending }?.second
}
