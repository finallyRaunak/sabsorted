package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.SeenMarks

/** `seen` of a row, or the alerted mark of a held file. A last copy and a problem have nowhere to note it. */
class StoredSeenMarks(
    private val store: ReceiveStore,
    private val held: HeldFiles,
    /** The same as [ReceiveStore.setSeen], for a picture message. */
    private val pictureSeen: (ref: MessageRef, dateMs: Long, seen: Boolean) -> Boolean,
) : SeenMarks {
    override fun set(
        key: AlertKey,
        seen: Boolean,
    ): Boolean =
        runCatching {
            when (key) {
                is AlertKey.Row -> {
                    if (key.ref.kind == MessageKind.SMS) {
                        store.setSeen(key.ref, key.arrivedMs, seen)
                    } else {
                        pictureSeen(key.ref, key.arrivedMs, seen)
                    }
                }

                is AlertKey.Held -> {
                    held.markAlerted(key.fileId, seen)
                }

                is AlertKey.LastCopy, is AlertKey.Problem -> {
                    false
                }
            }
        }.getOrDefault(false)

    override fun isSeen(key: AlertKey): Boolean? =
        runCatching {
            when (key) {
                is AlertKey.Row -> store.isSeen(key.ref, key.arrivedMs)
                is AlertKey.Held -> held.list().firstOrNull { it.id == key.fileId }?.isAlerted
                is AlertKey.LastCopy, is AlertKey.Problem -> null
            }
        }.getOrNull()
}
