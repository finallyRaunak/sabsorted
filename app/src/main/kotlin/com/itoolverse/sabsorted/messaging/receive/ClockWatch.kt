// Notes the last time the app saw, a clock that jumped and one that went back (DATA-37, a message's time).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.settings.BinStep
import com.itoolverse.sabsorted.data.settings.ClockJump
import com.itoolverse.sabsorted.data.settings.ClockStep
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.HighestIds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.math.abs

/** A change of the clock smaller than this is an ordinary correction. */
private const val TOLERANCE_MS = 60_000L
private const val DAY_MS = 24 * 60 * 60 * 1_000L
private const val SUSPENDING_MS = 7 * DAY_MS

/**
 * How much further the clock went than time since boot did, since the last time seen. Null where that cannot be
 * told: no time was noted yet, or the phone was restarted in between.
 */
private fun PhoneState.drift(
    nowMs: Long,
    elapsedMs: Long,
    boot: Int,
): Long? {
    val seen = lastSeenMs
    val seenElapsed = lastSeenElapsedMs?.takeIf { lastSeenBoot == boot && elapsedMs >= it }
    return if (seen == null || seenElapsed == null) null else (nowMs - seen) - (elapsedMs - seenElapsed)
}

/** Whether the clock was moved since the last time seen, as far as time since boot tells. Nothing is written. */
fun PhoneState.isClockMoved(
    nowMs: Long,
    elapsedMs: Long,
    boot: Int,
): Boolean = drift(nowMs, elapsedMs, boot)?.let { it > TOLERANCE_MS || it < -TOLERANCE_MS } == true

/** A day has gone since the jump: by time since boot where the phone was not restarted, else by the clock. */
fun ClockJump.isOver(
    nowMs: Long,
    elapsedMs: Long,
    boot: Int,
): Boolean =
    if (boot == bootCount && elapsedMs >= this.elapsedMs) {
        elapsedMs - this.elapsedMs >= DAY_MS
    } else {
        nowMs - seenAtMs >= DAY_MS
    }

// In place of the time since boot: a forward step was noted after a restart, and is not yet corrected for.
private const val CORRECTION_DUE = -1L

/**
 * The clock has moved forward again: against time since boot or, after a restart, past the time it came from or
 * by a forward step that [ClockWatch] noted. What was binned since the step back is then to be corrected.
 */
fun BinStep.isOver(
    nowMs: Long,
    elapsedMs: Long,
    boot: Int,
): Boolean =
    if (boot == bootCount) {
        (nowMs - toMs) - (elapsedMs - this.elapsedMs) > TOLERANCE_MS
    } else {
        this.elapsedMs == CORRECTION_DUE || nowMs > fromMs
    }

/**
 * What is to be stored once the bin times are corrected, or null to clear it. A step of an earlier boot stays
 * until the clock is past where it came from.
 */
fun BinStep.afterCorrection(
    nowMs: Long,
    boot: Int,
): BinStep? = if (boot == bootCount || nowMs > fromMs) null else copy(elapsedMs = 0)

// What automatic removal from the bin has to know of the change from the last time seen to now.
private fun PhoneState.noted(
    nowMs: Long,
    elapsedMs: Long,
    boot: Int,
): PhoneState {
    val seen = lastSeenMs
    val drift = drift(nowMs, elapsedMs, boot)
    val after = copy(lastSeenMs = nowMs, lastSeenElapsedMs = elapsedMs, lastSeenBoot = boot)
    val isSteady = drift != null && abs(drift) <= TOLERANCE_MS
    if (seen == null || isSteady) return after
    val passed = nowMs - seen
    val here = ClockJump(nowMs, elapsedMs, boot)
    val isSuspending = passed > SUSPENDING_MS
    val isBack = minOf(passed, drift ?: passed) < -TOLERANCE_MS
    // Any further jump starts a hold again, or two jumps could pass for a day.
    val isHolding = jump != null && drift != null
    // Also with a jump that suspends: a code of a minute ago must not pass for a day old.
    val starts = passed > DAY_MS || passed < -TOLERANCE_MS
    return after.copy(
        purgeSuspended = purgeSuspended || isSuspending,
        jump = if (isHolding || starts) here else jump,
        binStep =
            if (isBack) {
                steppedBack(nowMs - (drift ?: passed), nowMs, elapsedMs, boot)
            } else {
                binStep?.forward(drift ?: passed, boot)
            },
    )
}

// A forward step after a restart, also one that does not get as far as the clock came from.
private fun BinStep.forward(
    byMs: Long,
    boot: Int,
): BinStep = if (boot != bootCount && byMs > 0) copy(elapsedMs = CORRECTION_DUE) else this

// After several steps the lowest time the clock went to and the first it came from. The time since boot is the
// one that fits the lowest, so that a later move forward is still told against it.
private fun PhoneState.steppedBack(
    fromMs: Long,
    toMs: Long,
    elapsedMs: Long,
    boot: Int,
): BinStep {
    val lowest = minOf(toMs, binStep?.toMs ?: toMs)
    return BinStep(lowest, binStep?.fromMs ?: fromMs, elapsedMs - (toMs - lowest), boot)
}

/**
 * Run at every start, when the time is set, and after a received message is in the store. [noted] is a file of
 * its own for the highest ids of the last run, which are what tells the messages saved since a step back.
 */
@Suppress("LongParameterList") // What it reads and writes.
class ClockWatch(
    private val phoneState: PhoneStateRepository,
    private val noted: File,
    private val highestIds: suspend () -> HighestIds?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long,
    private val bootCount: () -> Int,
    private val files: SafeFiles = SafeFiles(),
) {
    /**
     * False when nothing could be saved, and then nothing is to be removed from the bin by the clock.
     * One note at a time, in all of the process: of two at once one would take the other's ids for the old ones.
     */
    suspend fun note(): Boolean = turn.withLock { noteNow() }

    private suspend fun noteNow(): Boolean {
        val phone = phoneState.readOrNull() ?: return false
        val nowMs = clock()
        val highest = highestIds()
        val before = readNoted()
        val seen = phone.lastSeenMs
        val isStepBack = seen != null && seen - nowMs > STEP_MS
        val step = if (isStepBack && before != null) stepFrom(phone.clockStep, before, seen, nowMs) else null
        // The step is saved before the ids it was told by are replaced.
        val elapsedNow = elapsed()
        val boot = bootCount()
        val isSaved = phoneState.update { it.noted(nowMs, elapsedNow, boot).copy(clockStep = step ?: it.clockStep) }
        if (isSaved && highest != null) {
            runCatching { files.replace(noted, "${highest.sms},${highest.mms}") }
        }
        return isSaved
    }

    // An earlier step that still counts keeps its lower ids: the messages since it are still to be told.
    private fun stepFrom(
        earlier: ClockStep?,
        before: HighestIds,
        seenMs: Long,
        nowMs: Long,
    ): ClockStep {
        val elapsedNow = elapsed()
        val boot = bootCount()
        val held = earlier?.takeIf { it.isCounting(nowMs, elapsedNow, boot) }
        return ClockStep(
            nowMs,
            maxOf(seenMs, held?.fromMs ?: seenMs),
            elapsedNow,
            boot,
            minOf(before.sms, held?.highestSms ?: before.sms),
            minOf(before.mms, held?.highestMms ?: before.mms),
        )
    }

    private fun readNoted(): HighestIds? =
        runCatching {
            val (sms, mms) = noted.readText().split(',')
            HighestIds(sms.toLong(), mms.toLong())
        }.getOrNull()

    private companion object {
        const val STEP_MS = 60 * 60 * 1_000L
        val turn = Mutex()
    }
}
