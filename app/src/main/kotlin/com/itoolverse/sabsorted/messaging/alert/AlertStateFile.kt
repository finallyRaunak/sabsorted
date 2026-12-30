package com.itoolverse.sabsorted.messaging.alert

/** The alert snapshot on disk. Nothing here throws. */
interface AlertStateFile {
    /** Null: missing, unreadable or from a newer version. Takes no lock. */
    fun read(): AlertState?

    /**
     * Writes what [change] makes of the state now. When it gives null the file stays as it is. One lock for the
     * process. False when the file could not be written, or is there, cannot be read and was not written; it then
     * holds what it held.
     */
    fun update(change: (AlertState?) -> AlertState?): Boolean

    /** Takes the file away, so that everything alerts. False when it stays. */
    fun delete(): Boolean
}
