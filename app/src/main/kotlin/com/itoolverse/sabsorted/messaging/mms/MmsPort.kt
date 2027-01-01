package com.itoolverse.sabsorted.messaging.mms

/**
 * Android's side of fetching a picture message and answering the network's server, and the two clocks that tell
 * how long ago a fetch was asked for. A file is named, never given as a path.
 */
interface MmsPort {
    /**
     * Asks Android to fetch [location] into the file [file], for the SIM [subId]. Returns at once; the result
     * comes back under [address]. Only Android's MMS service is let write the file. May throw.
     */
    fun fetch(
        location: String,
        file: String,
        subId: Int?,
        address: MmsAddress,
    )

    /** Sends the bytes of [file] to the server. [location] is where the message was fetched from. May throw. */
    fun send(
        file: String,
        location: String,
        subId: Int?,
        address: MmsAddress,
    )

    /** Whether the network of the SIM [subId] wants the notice's transaction id after the address. May throw. */
    fun appendsTransactionId(subId: Int?): Boolean

    /** Ends what Android was let do with [file]. */
    fun release(file: String)

    fun isRoaming(subId: Int?): Boolean

    /** Negative when it cannot be read. */
    fun bootCount(): Int

    /** Time since boot, sleep included. */
    fun elapsedMs(): Long
}
