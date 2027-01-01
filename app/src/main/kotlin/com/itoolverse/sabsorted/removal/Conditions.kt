// Whether automatic removal may remove anything now (DATA-40, DATA-37).

package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.messaging.receive.isClockMoved
import com.itoolverse.sabsorted.messaging.receive.isOver
import com.itoolverse.sabsorted.messaging.receive.isToCorrect
import com.itoolverse.sabsorted.messaging.receive.readOrNull
import kotlinx.coroutines.flow.first
import kotlin.coroutines.cancellation.CancellationException

internal const val DAY_MS = 24 * 60 * 60 * 1_000L

internal class Conditions(
    private val parts: RemovalParts,
) {
    // Settings that cannot be read are never taken for the defaults.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    suspend fun settings(): AppSettings? =
        try {
            parts.settings.settings.first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unreadable: Exception) {
            null
        }

    suspend fun phone(): PhoneState? = parts.phoneState.readOrNull()

    /** The clock jumped, and a day has not gone since or nothing was noted of it yet. */
    fun isHeld(phone: PhoneState): Boolean {
        val time = parts.time
        val now = time.nowMs()
        val elapsed = time.elapsedMs()
        val boot = time.bootCount()
        return phone.jump?.isOver(now, elapsed, boot) == false ||
            phone.binStep?.isToCorrect == true ||
            phone.isClockMoved(now, elapsed, boot)
    }

    /** Why nothing is to be removed by itself now, or null. */
    @Suppress("ReturnCount") // One for each reason.
    suspend fun wait(): RemovalWait? {
        if (!parts.access.isReady()) return RemovalWait.NO_ROLE
        if (isRestoring()) return RemovalWait.RESTORE
        val settings = settings() ?: return RemovalWait.SETTINGS
        val phone = phone() ?: return RemovalWait.UNAVAILABLE
        return when {
            phone.isPurgeSuspended -> RemovalWait.SUSPENDED

            // No confirmed limit is never the default.
            phone.confirmedBinLimit != settings.binLimit -> RemovalWait.LIMIT_NOT_CONFIRMED

            isHeld(phone) -> RemovalWait.CLOCK

            else -> null
        }
    }

    // Where it cannot be told, one is taken to be unfinished.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun isRestoring(): Boolean =
        try {
            parts.isRestoring()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unknown: Exception) {
            true
        }

    /** The latest time a message can have been binned at and be due now. Null for never. */
    suspend fun latestDueBin(): Long? = settings()?.binLimit?.days?.let { parts.time.nowMs() - it * DAY_MS }
}
