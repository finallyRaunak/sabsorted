// What trying a held picture notice again asks of those who know picture messages.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.FoundRow
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** What a held notice says, as far as the alert of its row needs it. */
class ReadNotice(
    val sender: String?,
) {
    override fun toString() = "ReadNotice(content hidden)"
}

/** Nothing here opens a database or throws. */
interface HeldNotices {
    /** Null when its bytes cannot be read by this version of the app, or are no notice. */
    fun read(notice: HeldMessage.Notice): ReadNotice?

    /**
     * The rows of the notice in Android's store with the same transaction id, content location, SIM and arrival
     * time, all four. [FoundRow.dateMs] is the stored time, whole seconds times 1000.
     */
    fun find(notice: HeldMessage.Notice): StoreAnswer<List<FoundRow>>

    /** Puts the notice in the store, unseen. Its id, or 0 when it is not known to be there. */
    fun insert(notice: HeldMessage.Notice): Long

    /** As `ReceiveStore.setSeen`, for a picture message. */
    fun setSeen(
        id: Long,
        dateMs: Long,
    ): Boolean
}
