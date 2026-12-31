package com.itoolverse.sabsorted.messaging.send

import java.util.concurrent.atomic.AtomicLong

/**
 * How often the app went off screen: an undo time that began before the last of these ends without sending.
 * It holds no more than the number, so that the main thread can have it at once, also where no sender is made yet.
 */
class Departures {
    private val times = AtomicLong()

    /** Without any lock: a timer that looks after this sends nothing. */
    fun count() {
        times.incrementAndGet()
    }

    fun now() = times.get()
}
