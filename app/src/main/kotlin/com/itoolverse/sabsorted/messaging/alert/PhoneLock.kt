// Whether what an alert says can be read by someone who has not unlocked the phone.

package com.itoolverse.sabsorted.messaging.alert

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager

fun interface PhoneLock {
    /** A caller counts a phone that cannot be asked as locked. */
    fun isLocked(): Boolean
}

class AndroidPhoneLock(
    private val context: Context,
) : PhoneLock {
    // A screen that is off counts too: the keyguard can come up a while after it, over the same alerts.
    override fun isLocked(): Boolean =
        context.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !context.getSystemService(PowerManager::class.java).isInteractive
}
