// Which messages of Android's store still count for an alert (DATA-18, a message's time).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.settings.ClockStep
import com.itoolverse.sabsorted.data.settings.PhoneState
import kotlin.math.abs

internal const val MISSED_WINDOW_MS = 24 * 60 * 60 * 1_000L
private const val MILLIS_IN_SECOND = 1_000L

/** The rules as they stand at [nowMs]. A null [phone] state is one that cannot be read. */
internal class AlertWindow(
    private val phone: PhoneState?,
    private val floorMs: Long?,
    private val ownPackage: String,
    private val nowMs: Long,
    private val elapsedMs: Long,
    private val bootCount: Int,
) {
    /** The start of the 24 hours a missed alert counts for. */
    val sinceMs = nowMs - MISSED_WINDOW_MS

    /** No floor yet, the first time as SMS app: only what names this app, or no app, is looked at. */
    val isUndecided = floorMs == null && isFirstTime(phone)

    fun isUnclear(creator: String?) = isUndecided && creator != null && creator != ownPackage

    /** True only where `creator` is known to work and names another app: in doubt the message is ours. */
    fun isOthers(
        kind: MessageKind,
        creator: String?,
    ): Boolean {
        val isTrusted = if (kind == MessageKind.SMS) phone?.isSmsCreatorTrusted else phone?.isMmsCreatorTrusted
        return isTrusted == true && creator != null && creator != ownPackage
    }

    /** Ids above this were saved after the clock went back; null when no step counts any more. */
    fun aboveId(kind: MessageKind): Long? {
        val step = phone?.clockStep?.takeIf { it.isCounting(nowMs, elapsedMs, bootCount) } ?: return null
        return if (kind == MessageKind.SMS) step.highestSms else step.highestMms
    }

    /** Recent, and at or after the floor. [sentMs] is null or 0 when the network gave none. */
    fun counts(
        kind: MessageKind,
        id: Long,
        dateMs: Long,
        sentMs: Long?,
    ): Boolean {
        val sent = sentMs?.takeIf { it > 0 }
        // With no sent time the date is all there is, and the clock it came from was behind.
        val isSinceStep = sent == null && aboveId(kind)?.let { id > it } == true
        val latest = maxOf(dateMs, sent ?: dateMs)
        // Cut to the second for a picture message, whose times are kept so.
        val floor =
            floorMs?.let { if (kind == MessageKind.MMS) Math.floorDiv(it, MILLIS_IN_SECOND) * MILLIS_IN_SECOND else it }
        val isAfterFloor = floor == null || maxOf(dateMs, listDateOf(dateMs, sent)) >= floor
        return isSinceStep || (latest >= sinceMs && isAfterFloor)
    }
}

/** For 24 hours after the step, by time since boot or by the corrected clock. Either is enough. */
internal fun ClockStep.isCounting(
    nowMs: Long,
    elapsedNowMs: Long,
    bootNow: Int,
): Boolean =
    (bootCount == bootNow && elapsedNowMs - elapsedMs in 0..MISSED_WINDOW_MS) ||
        abs(nowMs - fromMs) < MISSED_WINDOW_MS
