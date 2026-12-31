// What a tap on an alert or one of its buttons sends, and where.

package com.itoolverse.sabsorted.messaging.alert

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

const val EXTRA_TAG = "tag"
const val EXTRA_HEARD = "heard"
const val EXTRA_CODE = "code"
const val EXTRA_INDEX = "index"
const val EXTRA_SUB = "sub"

/** The button named the SIM of [EXTRA_SUB], so tapping it chose that SIM. */
const val EXTRA_SIM_SHOWN = "simShown"
const val EXTRA_CHAT = "chat"

/** Copy: a locked phone is to be unlocked first. */
const val EXTRA_UNLOCK = "unlock"

/** What the intent of [this] carries, read back by [alertWant]. */
internal fun AlertTap.extras(): Map<String, Any> =
    buildMap {
        put(EXTRA_TAG, tag)
        put(EXTRA_HEARD, heard)
        put(EXTRA_INDEX, index)
        put(EXTRA_UNLOCK, unlockFirst)
        code?.let { put(EXTRA_CODE, it) }
        subId?.let {
            put(EXTRA_SUB, it)
            put(EXTRA_SIM_SHOWN, slot != null)
        }
        chatKey?.let { put(EXTRA_CHAT, it) }
    }

/** The key under which the answer typed into an alert arrives. */
const val REPLY_TEXT = "reply_text"

private const val SCHEME = "sabsorted-alert"

/** The PendingIntent behind each tap. May throw. */
interface AlertIntents {
    fun of(tap: AlertTap): PendingIntent
}

/**
 * Explicit intents to the app's own [screen] and [receiver]. The action is the name of the [TapKind]. The
 * address holds the tag and numbers, so that no two taps share a PendingIntent, and none carries what another
 * was given.
 */
class ExplicitAlertIntents(
    private val context: Context,
    private val screen: Class<*>,
    private val receiver: Class<*>,
) : AlertIntents {
    override fun of(tap: AlertTap): PendingIntent {
        val opensScreen =
            when (tap.kind) {
                TapKind.MESSAGE, TapKind.CHAT, TapKind.APP -> true

                // Before Android 12 a button cannot ask to unlock; Android does so before it opens a screen.
                TapKind.COPY -> tap.asksApp || (tap.unlockFirst && Build.VERSION.SDK_INT < Build.VERSION_CODES.S)

                TapKind.SWIPED, TapKind.MARK_READ, TapKind.REPLY -> false
            }
        val intent =
            Intent(context, if (opensScreen) screen else receiver)
                .setAction(tap.kind.name)
                .setData(address(tap))
        tap.extras().forEach { (name, value) -> intent.put(name, value) }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or changeable(tap.kind)
        return if (opensScreen) {
            PendingIntent.getActivity(context, 0, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        } else {
            PendingIntent.getBroadcast(context, 0, intent, flags)
        }
    }

    private fun Intent.put(
        name: String,
        value: Any,
    ) {
        when (value) {
            is Boolean -> putExtra(name, value)
            is Int -> putExtra(name, value)
            is Long -> putExtra(name, value)
            else -> putExtra(name, value.toString())
        }
    }

    private fun address(tap: AlertTap): Uri =
        Uri
            .Builder()
            .scheme(SCHEME)
            .appendPath(tap.kind.name)
            .appendPath(tap.index.toString())
            .appendPath(tap.heard.toString())
            .appendPath(tap.tag)
            .build()

    // Android writes the typed answer into the intent, so that one alone can be changed.
    private fun changeable(kind: TapKind): Int =
        when {
            kind != TapKind.REPLY -> PendingIntent.FLAG_IMMUTABLE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> PendingIntent.FLAG_MUTABLE
            else -> 0
        }
}
