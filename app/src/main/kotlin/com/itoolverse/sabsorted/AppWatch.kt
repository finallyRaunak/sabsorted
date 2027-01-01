package com.itoolverse.sabsorted

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.itoolverse.sabsorted.messaging.mms.PictureSender
import com.itoolverse.sabsorted.messaging.send.Departures
import com.itoolverse.sabsorted.messaging.send.Sender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Calls [left] when the last screen of the app goes away, which turning the phone does not count as. */
class ScreensWatch(
    private val left: () -> Unit,
) : Application.ActivityLifecycleCallbacks {
    private var started = 0

    override fun onActivityStarted(activity: Activity) {
        started++
    }

    override fun onActivityStopped(activity: Activity) {
        started--
        if (started == 0 && !activity.isChangingConfigurations) left()
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit

    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * What leaving the app does. It is counted here and now, on the thread that learns of it, so that an undo time that
 * ends next sends nothing. The giving back waits for the database, and is left to [scope], where [sender] and
 * [pictures] are made if they were not: one made only now has nothing that waits.
 */
internal fun leaveTheApp(
    departures: Departures,
    scope: CoroutineScope,
    sender: () -> Sender,
    pictures: () -> PictureSender,
) {
    departures.count()
    scope.launch { runCatching { sender().giveBackLeft() } }
    scope.launch { runCatching { pictures().giveBackLeft() } }
}

/** Heard only while the process lives, so nothing may depend on it. Both are called on the main thread. */
class PhoneWatch(
    private val screenChanged: () -> Unit,
    private val languageChanged: () -> Unit,
) : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_LOCALE_CHANGED) languageChanged() else screenChanged()
    }

    fun register(context: Context) {
        val actions =
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_LOCALE_CHANGED)
            }
        // Open, as the word of the unlocking comes from Android's lock screen, which is an app of its own to Android.
        // No other app can send any of these.
        ContextCompat.registerReceiver(context, this, actions, ContextCompat.RECEIVER_EXPORTED)
    }
}
