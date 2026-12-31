package com.itoolverse.sabsorted.messaging.alert

import android.os.SystemClock
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The poster's clock. [now] is time since boot, as the poster measures waits by it and sets it beside the time
 * since boot at which a message was received; a wall clock can be set back under either.
 */
class WakingClock(
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : AlertClock {
    private val lock = ReentrantLock()
    private val woken = lock.newCondition()

    // Under [lock]. Set by a wake that no pause has taken yet.
    private var isWoken = false

    override fun now() = now.invoke()

    /** An interrupt ends no pause early, and the thread is still interrupted afterwards. */
    @Suppress("SwallowedException") // The interrupt is passed on, on the thread itself.
    override fun pause(ms: Long) {
        if (ms <= 0) return
        var isInterrupted = false
        lock.withLock {
            var left = TimeUnit.MILLISECONDS.toNanos(ms)
            while (!isWoken && left > 0) {
                val from = System.nanoTime()
                try {
                    left = woken.awaitNanos(left)
                } catch (interrupted: InterruptedException) {
                    isInterrupted = true
                    left -= System.nanoTime() - from
                }
            }
            isWoken = false
        }
        if (isInterrupted) Thread.currentThread().interrupt()
    }

    override fun wake() =
        lock.withLock {
            isWoken = true
            woken.signalAll()
        }
}
