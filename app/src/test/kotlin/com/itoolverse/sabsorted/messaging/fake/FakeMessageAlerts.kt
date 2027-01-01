package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.SeenMarks
import com.itoolverse.sabsorted.parser.AlertChannel

/**
 * Alerts that only take notes. A post is confirmed at once, and writes its mark through [marks], unless
 * [confirms] is false: then [confirmAll] does it.
 */
class FakeMessageAlerts(
    var marks: SeenMarks? = null,
) : MessageAlerts {
    val posted = mutableListOf<NewAlert>()
    val removed = mutableListOf<AlertKey>()
    var confirms = true

    /** How a post that is not held back ends. */
    var end = AlertEnd.SHOWING
    val problems = mutableListOf<AlertKey.Problem>()

    /** How many of the next posts throw. */
    var throwNext = 0
    var onPost: (NewAlert) -> Unit = {}
    private val open = mutableListOf<() -> Unit>()

    /** What went through [postMissed], and what was only counted. */
    val missed = mutableListOf<NewAlert>()
    val counted = mutableListOf<AlertKey>()

    /** Each time an alert made a sound, by its tag. */
    val sounds = mutableListOf<String>()

    /** The tags that are listed. A test clears it as a restart or a swipe does. */
    val listed = mutableSetOf<String>()

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) = take(alert, isMissed = false, done)

    private fun take(
        alert: NewAlert,
        isMissed: Boolean,
        done: (AlertEnd) -> Unit,
    ) {
        if (throwNext > 0) {
            throwNext--
            error("made-up failure")
        }
        posted.add(alert)
        onPost(alert)
        open.add {
            val ended = if (alert.way == AlertWay.HOLD_BACK) AlertEnd.HELD_BACK else end
            val isQuiet = alert.way != AlertWay.SOUND || (isMissed && alert.key.tag in listed)
            if (ended == AlertEnd.SHOWING) {
                if (!isQuiet) sounds.add(alert.key.tag)
                listed.add(alert.key.tag)
                if (alert.channel == AlertChannel.CODES) asCode.add(alert.key.tag)
            }
            if (ended != AlertEnd.NOT_SHOWING && ended != AlertEnd.NOT_ALLOWED) marks?.set(alert.key, true)
            done(ended)
        }
        if (confirms) confirmAll()
    }

    fun confirmAll() {
        val waiting = open.toList()
        open.clear()
        waiting.forEach { it() }
    }

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        missed.add(alert)
        take(alert, isMissed = true, done)
    }

    override fun count(
        keys: List<Pair<AlertKey, Long>>,
        silent: Set<AlertKey>,
        done: (AlertEnd) -> Unit,
    ) {
        val isAllowed = end != AlertEnd.NOT_ALLOWED && end != AlertEnd.NOT_SHOWING
        if (isAllowed) {
            keys.forEach { (key, _) ->
                counted.add(key)
                marks?.set(key, true)
            }
        }
        done(if (isAllowed) AlertEnd.COUNTED else end)
    }

    /** What was updated, and how often one was that showed nowhere. */
    val updated = mutableListOf<NewAlert>()
    var updatedUnlisted = 0

    /** The tags that are listed on the codes channel. */
    private val asCode = mutableSetOf<String>()

    override fun update(alert: NewAlert) {
        updated.add(alert)
        if (alert.key.tag !in listed) updatedUnlisted++
    }

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        post(new) {
            if (it == AlertEnd.SHOWING || it == AlertEnd.COUNTED) {
                removed.add(old)
                listed.remove(old.tag)
            }
            done(it)
        }
    }

    override fun problem(
        key: AlertKey.Problem,
        chatKey: String?,
    ) {
        problems.add(key)
    }

    override fun remove(key: AlertKey) {
        removed.add(key)
        listed.remove(key.tag)
    }

    override fun isShowing(key: AlertKey): Boolean = key.tag in listed

    override fun isShowingAsCode(key: AlertKey): Boolean = key.tag in listed && key.tag in asCode

    val silentChannels = mutableSetOf<AlertChannel>()

    override fun isSounding(channel: AlertChannel) = channel !in silentChannels

    override fun heldShowing(): List<AlertKey.Held> =
        listed.filter { it.startsWith("HELD:") }.map { AlertKey.Held(it.removePrefix("HELD:")) }
}
