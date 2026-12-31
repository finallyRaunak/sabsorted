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
        if (kept.now() == null) {
            // The first time with a store that cannot be read, the next run decides.
            kept.startAt(phone?.alertFloorMs ?: firstFloor(phone, nowMs) ?: return)
        }
        lowerFromTheFuture(kept, phone, nowMs)
        val current = kept.now()
        phoneState.update { it.copy(hadRole = true, alertFloorMs = current ?: it.alertFloorMs) }
    }

    // Now, the first time the app is the SMS app, but no later than a message it has saved. When that cannot be
    // told, or after it, the start of the window: a later time could silence a message saved and not alerted.
    private fun firstFloor(
        phone: PhoneState?,
        nowMs: Long,
    ): Long? {
        if (!isFirstTime(phone)) return nowMs - MISSED_WINDOW_MS
        return unseenSince(nowMs - MISSED_WINDOW_MS)?.let { unseen ->
            val own = unseen.filter { it.creator == ownPackage }
            minOf(nowMs, own.minOfOrNull { it.dateMs } ?: nowMs)
        }
    }

    // After the clock went back. Never past a message that may still be owed its alert.
    private fun lowerFromTheFuture(
        kept: AlertFloor,
        phone: PhoneState?,
        nowMs: Long,
    ) {
        if ((kept.now() ?: return) <= nowMs) return
        lowerTo(kept, phone, nowMs)
    }

    private fun lowerTo(
        kept: AlertFloor,
        phone: PhoneState?,
        nowMs: Long,
    ) {
        val window = AlertWindow(phone, null, ownPackage, nowMs, 0, 0)
        val unseen = unseenSince(window.sinceMs) ?: return
        val owed =
            unseen
                .filterNot { window.isOthers(it.ref.kind, it.creator) }
                .minOfOrNull { it.dateMs }
        kept.lowerTo(minOf(nowMs, owed ?: nowMs))
    }

    /** Null when the store gives no answer for a kind, which is not the same as none. */
    private fun unseenSince(sinceMs: Long): List<UnseenRow>? =
        MessageKind.entries.flatMap {
            (store().unseen(it, sinceMs) as? StoreAnswer.Rows)?.value ?: return null
        }
}

/** The app has never yet been the SMS app, as far as is known for sure. */
internal fun isFirstTime(phone: PhoneState?) = phone != null && !phone.hadRole && !phone.phoneStateWasReset
