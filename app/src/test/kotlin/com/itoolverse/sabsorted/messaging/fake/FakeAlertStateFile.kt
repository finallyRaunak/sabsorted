package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertStateFile

/** The alert snapshot in memory. [writes] false: as with a full disk, and then a write changes nothing. */
class FakeAlertStateFile(
    var state: AlertState? = null,
) : AlertStateFile {
    var writes = true
    var deletes = true

    override fun read() = state

    override fun update(change: (AlertState?) -> AlertState?): Boolean {
        val next = change(state) ?: return true
        if (writes) state = next
        return writes
    }

    override fun delete(): Boolean {
        if (deletes) state = null
        return deletes
    }
}
