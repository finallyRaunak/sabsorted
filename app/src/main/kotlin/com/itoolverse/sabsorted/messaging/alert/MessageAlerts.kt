package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.CodeResult

enum class AlertContent {
    TEXT,
    PICTURE_WAITING,
    UNREADABLE,
    UNREADABLE_PICTURE,
    NOT_KEPT_UNREADABLE,
    NOT_KEPT_PICTURE,
    LAST_COPY,
}

/** What sorting found after the alert. */
enum class AlertMark { NONE, POSSIBLE_SCAM, MOVED_TO_SPAM }

/** [HOLD_BACK]: no alert at all, on purpose. */
enum class AlertWay { SOUND, SILENT, HOLD_BACK }

/** After the first three the message counts as alerted. After the others it is tried again at the next start. */
enum class AlertEnd { SHOWING, COUNTED, HELD_BACK, NOT_SHOWING, NOT_ALLOWED }

/** [receivedElapsedMs]: time since boot when this process received it; null for one found later. */
@Suppress("LongParameterList") // What an alert is made from.
class NewAlert(
    val key: AlertKey,
    val chatKey: String?,
    val sender: String?,
    val body: String?,
    val codes: CodeResult?,
    val channel: AlertChannel,
    val way: AlertWay,
    val listDateMs: Long,
    val receivedElapsedMs: Long?,
    val subId: Int?,
    val content: AlertContent,
    val mark: AlertMark = AlertMark.NONE,
) {
    override fun toString() = "NewAlert(${key.tag}, $channel, $way)"
}

/**
 * The app's alerts. It alone writes, through [SeenMarks], whether a message was alerted. Nothing here throws, and
 * every `done` is called exactly once, on any thread.
 */
@Suppress("TooManyFunctions") // One for each thing done with an alert or asked about one.
interface MessageAlerts {
    /** Returns once posted, before it is known whether Android shows it. */
    fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    )

    /** As [post], but without a sound when the alert is already there. */
    fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    )

    /**
     * Counts messages in the summary, without alerts of their own. Each with the time lists show it by. Those in
     * [silent] would have made no sound by themselves; the summary sounds only for one of the others.
     */
    fun count(
        keys: List<Pair<AlertKey, Long>>,
        silent: Set<AlertKey>,
        done: (AlertEnd) -> Unit,
    )

    /** As [count], where every one of them may sound. */
    fun count(
        keys: List<Pair<AlertKey, Long>>,
        done: (AlertEnd) -> Unit,
    ) = count(keys, emptySet(), done)

    /** Changes an alert that is showing, without a sound. */
    fun update(alert: NewAlert)

    /** [old] goes only once [new] is there. */
    fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    )

    fun problem(
        key: AlertKey.Problem,
        chatKey: String?,
    )

    /** Marks nothing. */
    fun remove(key: AlertKey)

    fun isShowing(key: AlertKey): Boolean

    /** It is showing, and as a code, on the codes channel. False also when that cannot be asked. */
    fun isShowingAsCode(key: AlertKey): Boolean

    /** An alert on [channel] makes a sound: it is on, and has one. False also when that cannot be asked. */
    fun isSounding(channel: AlertChannel): Boolean

    /** The alerts of held messages that are showing. Empty also when that cannot be asked. */
    fun heldShowing(): List<AlertKey.Held>
}

/** Notes at the message itself whether it was alerted. Called by [MessageAlerts] alone. */
interface SeenMarks {
    /** False when nothing was written. */
    fun set(
        key: AlertKey,
        seen: Boolean,
    ): Boolean

    /** Whether [key] is noted as alerted. Null when that cannot be read. */
    fun isSeen(key: AlertKey): Boolean?
}
