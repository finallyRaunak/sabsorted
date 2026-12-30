// What this process has heard each message do, for a code that only full sorting finds (DATA-16).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.parser.AlertChannel

/** The strongest last: a later, quieter change of an alert takes nothing back. */
enum class Heard { SILENT, HELD_BACK, SOUNDED, ON_CODES }

/** In memory only. The latest [most] messages are remembered. */
class AlertMemory(
    private val most: Int = 500,
) {
    private val heard = LinkedHashMap<AlertKey.Row, Heard>()

    @Synchronized
    fun of(key: AlertKey.Row): Heard? = heard[key]

    @Synchronized
    fun note(
        key: AlertKey.Row,
        heard: Heard,
    ) {
        this.heard[key] = maxOf(heard, this.heard[key] ?: heard)
        if (this.heard.size > most) this.heard.remove(this.heard.keys.first())
    }
}

/**
 * [alerts], with what each alert of a message did noted in [memory]. Every path alerts through it. [onCodes] is
 * told of a message whose alert shows on the codes channel; it returns at once.
 */
class RecordedAlerts(
    private val alerts: MessageAlerts,
    private val memory: AlertMemory,
    private val onCodes: (AlertKey.Row) -> Unit,
) : MessageAlerts by alerts {
    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = alerts.post(alert, noting(alert, done))

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = alerts.postMissed(alert, noting(alert, done))

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = alerts.replace(old, new, noting(new, done))

    // Noted before the caller hears of the end, and so before the message leaves the hand.
    private fun noting(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ): (AlertEnd) -> Unit =
        { end ->
            val key = alert.key as? AlertKey.Row
            val heard = heardOf(alert, end)
            if (key != null && heard != null) {
                memory.note(key, heard)
                if (heard == Heard.ON_CODES) receiving { onCodes(key) }
            }
            done(end)
        }

    private fun heardOf(
        alert: NewAlert,
        end: AlertEnd,
    ): Heard? {
        val isQuietChannel = alert.channel == AlertChannel.OFFERS || alert.channel == AlertChannel.SPAM
        return when {
            end == AlertEnd.HELD_BACK -> Heard.HELD_BACK
            end != AlertEnd.SHOWING -> null
            alert.channel == AlertChannel.CODES -> Heard.ON_CODES
            alert.way == AlertWay.SOUND && !isQuietChannel -> Heard.SOUNDED
            else -> Heard.SILENT
        }
    }
}
