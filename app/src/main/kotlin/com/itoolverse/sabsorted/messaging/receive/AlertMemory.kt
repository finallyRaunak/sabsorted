// What this process has heard each message do, for a code that only full sorting finds (DATA-16).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.parser.AlertChannel

/**
 * The strongest last: a later, quieter change of an alert takes nothing back. [ON_CODES] is a sound made on the
 * codes channel; one posted there without a sound is [SILENT].
 */
enum class Heard { SILENT, HELD_BACK, SOUNDED, ON_CODES }

/** In memory only. The latest [most] messages are remembered. */
class AlertMemory(
    private val most: Int = 500,
) {
    private val heard = LinkedHashMap<AlertKey, Heard>()

    @Synchronized
    fun of(key: AlertKey): Heard? = heard[key]

    @Synchronized
    fun note(
        key: AlertKey,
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
            val key = alert.key
            heardOf(alert, end)?.let { memory.note(key, it) }
            val isShowingOnCodes = end == AlertEnd.SHOWING && alert.channel == AlertChannel.CODES
            if (isShowingOnCodes && key is AlertKey.Row) receiving { onCodes(key) }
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

            alert.way != AlertWay.SOUND || isQuietChannel -> Heard.SILENT

            // Once on that channel a code is done, also where the person has taken its sound away.
            alert.channel == AlertChannel.CODES -> Heard.ON_CODES

            // With no sound, or no answer, it was not heard: better twice than never.
            alerts.isSounding(alert.channel) -> Heard.SOUNDED

            else -> Heard.SILENT
        }
    }
}
