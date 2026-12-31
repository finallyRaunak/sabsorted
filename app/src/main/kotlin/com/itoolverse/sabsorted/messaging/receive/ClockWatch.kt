// Notes the last time the app saw, and a clock that went back (DATA-37, a message's time).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.settings.ClockStep
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.HighestIds
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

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
    // One note at a time, in all of the process: of two at once one would take the other's ids for the old ones.
    suspend fun note() = turn.withLock { noteNow() }

    private suspend fun noteNow() {
        val phone = phoneState.readOrNull() ?: return
        val nowMs = clock()
        val highest = highestIds()
        val before = readNoted()
        val seen = phone.lastSeenMs
        val isStepBack = seen != null && seen - nowMs > STEP_MS
        val step = if (isStepBack && before != null) stepFrom(phone.clockStep, before, seen, nowMs) else null
        // The step is saved before the ids it was told by are replaced.
        val isSaved = phoneState.update { it.copy(lastSeenMs = nowMs, clockStep = step ?: it.clockStep) }
        if (isSaved && highest != null) {
            runCatching { files.replace(noted, "${highest.sms},${highest.mms}") }
        }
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
