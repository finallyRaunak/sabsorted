// The poster over the made-up phone, and made-up alerts to give it.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.CheckedPoster
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.parser.AlertChannel

class AlertRig(
    limit: Int = 50,
) {
    val life = FakeLife()
    val clock = FakeAlertClock()
    val android = FakeShownAlerts(clock, life, limit)
    val marks = FakeSeenMarks(life)
    val file = FakeSummaryFile(life)
    val executor = ManualExecutor()
    private val appLimit = limit

    /** The places kept free for what arrives next, and what that leaves. */
    val spare = limit / 5
    val room = limit - limit / 5

    var poster = newPoster()
        private set

    /** What `done` was told, by tag, one entry for each call. */
    val ends = mutableMapOf<String, MutableList<AlertEnd>>()

    private fun newPoster() = CheckedPoster(android, marks, file, { "group$it" }, clock, executor, appLimit)

    /** The process ends and a new one starts over the same phone. */
    fun restart() {
        executor.runAll()
        life.dieAt = Int.MAX_VALUE
        poster = newPoster()
    }

    fun done(key: AlertKey): (AlertEnd) -> Unit = { ends.getOrPut(key.tag) { mutableListOf() }.add(it) }

    fun post(vararg alerts: NewAlert) {
        alerts.forEach {
            poster.post(it, done(it.key))
            executor.runAll()
        }
    }

    /** Ordinary messages received now, oldest first. */
    fun ordinary(
        ids: LongRange,
        chat: (Long) -> String? = { null },
    ) = ids.map { alert(it, received = it, chat = chat(it)) }

    /** Posted, with the background work not run. */
    fun queue(alerts: List<NewAlert>) = alerts.forEach { poster.post(it, done(it.key)) }

    fun missed(alert: NewAlert) {
        poster.postMissed(alert, done(alert.key))
        executor.runAll()
    }

    fun end(alert: NewAlert) = ends[alert.key.tag]?.single()

    fun isSeen(alert: NewAlert) = marks.holds(alert.key)

    fun isShown(alert: NewAlert) = alert.key.tag in android.tags
}

fun rowKey(
    id: Long,
    date: Long = id,
) = AlertKey.Row(MessageRef(MessageKind.SMS, id), date)

/** [received]: time since boot when this process received it; null for one found later. */
@Suppress("LongParameterList") // What a test tells apart.
fun alert(
    id: Long,
    isCode: Boolean = false,
    date: Long = id,
    received: Long? = null,
    way: AlertWay = AlertWay.SOUND,
    chat: String? = null,
    key: AlertKey = rowKey(id, date),
    channel: AlertChannel = if (isCode) AlertChannel.CODES else AlertChannel.OTHER,
) = NewAlert(
    key = key,
    chatKey = chat,
    sender = "+91 00000 00001",
    body = "made-up text",
    codes = null,
    channel = channel,
    way = way,
    listDateMs = date,
    receivedElapsedMs = received,
    subId = 1,
    content = AlertContent.TEXT,
)

fun code(
    id: Long,
    date: Long = id,
    received: Long? = null,
) = alert(id, isCode = true, date = date, received = received)
