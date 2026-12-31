// What the buttons of an alert and a swipe do. The intent may find a new process: nothing here hangs on memory.

package com.itoolverse.sabsorted.messaging.alert

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.messaging.send.finishing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

class AlertActions(
    private val settling: AlertSettling,
    private val copy: (code: String?, unlockFirst: Boolean) -> Unit,
    private val read: ReadAction,
    private val reply: suspend (AlertWant) -> Unit,
) {
    /** What came to the receiver. Never throws. */
    suspend fun on(want: AlertWant) {
        orNull {
            when (want.kind) {
                TapKind.SWIPED -> {
                    settling.settle(want)
                }

                TapKind.COPY -> {
                    copy(want.code, want.unlockFirst)
                }

                TapKind.REPLY -> {
                    reply(want)
                }

                TapKind.MARK_READ -> {
                    val row = want.key as? AlertKey.Row
                    // The alert goes only when the store took it.
                    if (row != null && read.mark(row)) settling.settle(want)
                }

                TapKind.MESSAGE, TapKind.CHAT, TapKind.APP -> {
                    Unit
                }
            }
        }
    }

    /** A tap that opens a screen. The only copy of a message stays; a group's header is never settled. */
    fun tapped(want: AlertWant) {
        val opens = want.kind == TapKind.MESSAGE || want.kind == TapKind.CHAT || want.kind == TapKind.APP
        val stays = want.key is AlertKey.LastCopy || want.tag.startsWith(HEADER_PREFIX)
        if (opens && !stays) settling.settle(want)
    }

    /** What came to the screen. Where the app is to go; null when there is nothing to open. */
    fun opened(want: AlertWant): OpenTarget? =
        when (want.kind) {
            TapKind.MESSAGE, TapKind.CHAT, TapKind.APP -> {
                runCatching { tapped(want) }
                want.target()
            }

            // Without a code, as under app lock, the app asks to unlock and then reads it.
            TapKind.COPY -> {
                if (want.code == null) {
                    want.target()
                } else {
                    runCatching { copy(want.code, want.unlockFirst) }
                    null
                }
            }

            TapKind.SWIPED, TapKind.MARK_READ, TapKind.REPLY -> {
                null
            }
        }
}

/** The application gives the receiver and the activity what a tap asks for. */
interface AlertActionSource {
    fun alertActions(): AlertActions

    /** Shows [target]. Until the screens for a message and a chat exist, the main screen. */
    fun openScreen(
        from: Context,
        target: OpenTarget,
    )
}

class AlertActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val source = context.applicationContext as? AlertActionSource ?: return
        val want = intent.alertWant() ?: return
        val pending = goAsync()
        scope.finishing(pending::finish) { source.alertActions().on(want) }
    }
}
