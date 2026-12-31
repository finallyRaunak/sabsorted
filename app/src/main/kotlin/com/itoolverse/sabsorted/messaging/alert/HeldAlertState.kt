package com.itoolverse.sabsorted.messaging.alert

/**
 * The alert state kept in memory, so that the building of an alert reads no file. Every change of the file has to
 * go through here; the app is the only one that writes it.
 */
class HeldAlertState(
    private val file: AlertStateFile,
) : AlertStateFile {
    private val lock = Any()
    private var held: AlertState? = null
    private var changes = 0

    override fun read(): AlertState? {
        val before =
            synchronized(lock) {
                held?.let { return it }
                changes
            }
        // Outside the lock: a change being written must not delay an alert.
        val read = file.read()
        synchronized(lock) { if (before == changes) held = read }
        return read
    }

    override fun update(change: (AlertState?) -> AlertState?): Boolean = forgetting { file.update(change) }

    override fun delete(): Boolean = forgetting { file.delete() }

    private fun forgetting(write: () -> Boolean): Boolean =
        try {
            write()
        } finally {
            synchronized(lock) {
                changes++
                held = null
            }
        }
}
