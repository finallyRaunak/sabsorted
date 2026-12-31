// Deliveries whose alert is not yet settled, so that a second copy of one rings no second time (RECV-4).

package com.itoolverse.sabsorted.messaging.receive

import java.util.concurrent.atomic.AtomicBoolean

/** Posts one alert. [isRepeat]: the same delivery has its alert. [settled] is told whether this one is there. */
internal typealias Send = (isRepeat: Boolean, settled: (isShown: Boolean) -> Unit) -> Unit

/** In memory only, and gone with the process: a copy that waits here is unseen in the store until it is posted. */
class Unsettled {
    private val waiting = HashMap<Any, MutableList<(Boolean) -> Unit>>()

    /**
     * Sends at once, unless a delivery of the same [key] is still on its way: then it is sent when that one is
     * settled, as a repeat if that one is there and as its own alert if not. Nothing waits here. A null [key] is
     * never the same as another.
     */
    internal fun post(
        key: Any?,
        send: Send,
    ) {
        if (key == null) return send(false) {}
        if (follows(key, send)) return
        val isSettled = AtomicBoolean()
        send(false) { isShown ->
            if (isSettled.compareAndSet(false, true)) {
                synchronized(waiting) { waiting.remove(key) }.orEmpty().forEach { it(isShown) }
            }
        }
    }

    private fun follows(
        key: Any,
        send: Send,
    ): Boolean =
        synchronized(waiting) {
            val followers = waiting[key]
            if (followers == null) {
                waiting[key] = mutableListOf()
            } else {
                followers.add { isShown -> if (isShown) send(true) {} else post(key, send) }
            }
            followers != null
        }
}
