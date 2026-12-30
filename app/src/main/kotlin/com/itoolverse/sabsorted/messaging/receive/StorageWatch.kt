// The warning that the phone is nearly full (RECV-5).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Warns once below 100 MB free, and again only after more than 200 MB were free. [warned] is a file that says a
 * warning was given.
 */
class StorageWatch(
    private val freeBytes: () -> Long,
    private val warned: File,
    private val alerts: () -> MessageAlerts,
    private val access: SmsAccess,
) {
    fun check() {
        if (!access.isReady()) return
        val free = freeBytes()
        val isWarned = warned.exists() || warned.absolutePath in given
        when {
            free < LOW_BYTES && !isWarned -> {
                alerts().problem(warning, null)
                // Also in memory: a full phone may not take the file.
                given.add(warned.absolutePath)
                runCatching { warned.createNewFile() }
            }

            free > ENOUGH_BYTES && isWarned -> {
                alerts().remove(warning)
                given.remove(warned.absolutePath)
                warned.delete()
            }
        }
    }

    private companion object {
        const val LOW_BYTES = 100 * 1024 * 1024L
        const val ENOUGH_BYTES = 200 * 1024 * 1024L
        val warning = AlertKey.Problem(ProblemKind.STORAGE_LOW)
        val given: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
