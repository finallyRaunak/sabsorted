// Sets and lowers the time from which missed alerts count (DATA-18, DATA-37).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.UnseenRow

/** Run at every start and when the role is regained, before the check for missed alerts. */
class FloorKeeper(
    private val floor: () -> AlertFloor,
    private val store: () -> ReceiveStore,
    private val phoneState: PhoneStateRepository,
    private val access: SmsAccess,
    private val ownPackage: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun keep() {
        if (!access.isReady()) return
        val phone = phoneState.readOrNull()
        val kept = floor()
        val nowMs = clock()
        if (kept.now() == null) kept.startAt(phone?.alertFloorMs ?: firstFloor(phone, nowMs))
        lowerFromTheFuture(kept, phone, nowMs)
        val current = kept.now()
        phoneState.update { it.copy(hadRole = true, alertFloorMs = current ?: it.alertFloorMs) }
    }

    // Now, the first time the app is the SMS app, but no later than a message it has saved. When that cannot be
    // told, or after it, the start of the window: a later time could silence a message saved and not alerted.
    private fun firstFloor(
        phone: PhoneState?,
        nowMs: Long,
    ): Long {
        val isFirst = phone != null && !phone.hadRole && !phone.phoneStateWasReset
        if (!isFirst) return nowMs - MISSED_WINDOW_MS
        val own = unseenSince(nowMs - MISSED_WINDOW_MS).filter { it.creator == ownPackage }
        return minOf(nowMs, own.minOfOrNull { it.dateMs } ?: nowMs)
    }

    // After the clock went back. Never past a message that may still be owed its alert.
    private fun lowerFromTheFuture(
        kept: AlertFloor,
        phone: PhoneState?,
        nowMs: Long,
    ) {
        if ((kept.now() ?: return) <= nowMs) return
        val window = AlertWindow(phone, null, ownPackage, nowMs, 0, 0)
        val owed =
            unseenSince(window.sinceMs)
                .filterNot { window.isOthers(it.ref.kind, it.creator) }
                .minOfOrNull { it.dateMs }
        kept.lowerTo(minOf(nowMs, owed ?: nowMs))
    }

    private fun unseenSince(sinceMs: Long): List<UnseenRow> =
        MessageKind.entries.flatMap {
            (store().unseen(it, sinceMs) as? StoreAnswer.Rows)?.value.orEmpty()
        }
}
