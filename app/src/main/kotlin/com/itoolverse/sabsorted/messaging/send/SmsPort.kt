package com.itoolverse.sabsorted.messaging.send

/** A SIM that is active now. [slot] counts from 0, [name] is what the phone calls it. */
data class Sim(
    val subId: Int,
    val slot: Int,
    val name: String?,
) {
    // A name may be a phone number.
    override fun toString() = "Sim($subId, $slot)"
}

/** Android's side of handing an SMS over, and the two clocks that tell how long ago that was. */
interface SmsPort {
    /** Empty when there is none. Null when that is not known: the query failed or the permission is missing. */
    fun sims(): List<Sim>?

    /** Null when the person has chosen none. */
    fun defaultSmsSim(): Int?

    /** [text] as Android divides it for that SIM. May throw. */
    fun parts(
        text: String,
        subId: Int,
    ): List<String>

    /**
     * Hands [parts] to Android for the SIM [subId], with one request per part. Throws when that SIM is not
     * active, and no other takes its place. After any throw it is not known whether the message goes.
     */
    fun send(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<ResultAddress>,
        delivered: List<ResultAddress>?,
    )

    /** Negative when it cannot be read. */
    fun bootCount(): Int

    /** Time since boot, sleep included. */
    fun elapsedMs(): Long

    /** As [elapsedMs], without the time the phone slept. */
    fun uptimeMs(): Long
}
