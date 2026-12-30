package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.SeenMarks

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

    /** How many of the next posts throw. */
    var throwNext = 0
    var onPost: (NewAlert) -> Unit = {}
    private val open = mutableListOf<() -> Unit>()

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        if (throwNext > 0) {
            throwNext--
            error("made-up failure")
        }
        posted.add(alert)
        onPost(alert)
        open.add {
            marks?.set(alert.key, true)
            done(if (alert.way == AlertWay.HOLD_BACK) AlertEnd.HELD_BACK else AlertEnd.SHOWING)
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
    ) = post(alert, done)

    override fun count(
        keys: List<Pair<AlertKey, Long>>,
        done: (AlertEnd) -> Unit,
    ) = done(AlertEnd.COUNTED)

    override fun update(alert: NewAlert) {
        posted.add(alert)
    }

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        removed.add(old)
        post(new, done)
    }

    override fun problem(
        key: AlertKey.Problem,
        chatKey: String?,
    ) = Unit

    override fun remove(key: AlertKey) {
        removed.add(key)
    }

    override fun isShowing(key: AlertKey): Boolean = posted.any { it.key == key } && key !in removed
}
