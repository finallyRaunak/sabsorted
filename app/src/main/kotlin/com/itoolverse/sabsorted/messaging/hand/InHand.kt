package com.itoolverse.sabsorted.messaging.hand

import com.itoolverse.sabsorted.data.model.MessageRef
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** One message being worked on. */
interface Hand {
    /** The message now has its row. */
    fun savedAs(ref: MessageRef)

    /** The work is over, however it went. A second release does nothing. */
    fun release()
}

/** The messages being worked on right now, in memory only. */
class InHand {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val hands = mutableSetOf<TakenHand>()
    private val waiting = mutableMapOf<MessageRef, MutableList<() -> Unit>>()

    /** True while a message is in hand that has no row yet. */
    val hasUnsaved: Boolean
        get() = lock.withLock { hands.any { it.ref == null } }

    fun take(): Hand {
        val hand = TakenHand(Thread.currentThread())
        lock.withLock { hands.add(hand) }
        return hand
    }

    fun holds(ref: MessageRef): Boolean = lock.withLock { hands.any { it.ref == ref } }

    /** Calls [then] once no hand holds [ref]. False, and no call, when none holds it now. */
    fun afterRelease(
        ref: MessageRef,
        then: () -> Unit,
    ): Boolean =
        lock.withLock {
            holds(ref).also { if (it) waiting.getOrPut(ref) { mutableListOf() }.add(then) }
        }

    /**
     * Blocks until no message is in hand, [limitMs] at most. Hands taken by the calling thread do not count:
     * a thread that is waiting here cannot go on to release them. False if the limit came first.
     */
    fun awaitEmpty(limitMs: Long): Boolean {
        val caller = Thread.currentThread()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limitMs)
        var interrupted = false
        val empty =
            lock.withLock {
                while (hands.any { it.taker !== caller } && deadline - System.nanoTime() > 0) {
                    // A thread that failed may carry an interrupt. The wait is still owed to the message.
                    runCatching { changed.awaitNanos(deadline - System.nanoTime()) }
                        .onFailure { interrupted = true }
                }
                hands.none { it.taker !== caller }
            }
        if (interrupted) caller.interrupt()
        return empty
    }

    private inner class TakenHand(
        val taker: Thread,
    ) : Hand {
        var ref: MessageRef? = null

        override fun savedAs(ref: MessageRef) = lock.withLock { this.ref = ref }

        override fun release() {
            val due =
                lock.withLock {
                    val isHeld = hands.remove(this)
                    changed.signalAll()
                    val ref = ref?.takeIf { isHeld && !holds(it) }
                    ref?.let { waiting.remove(it) }.orEmpty()
                }
            // Outside the lock. What one throws stops neither the others nor the release.
            due.forEach { runCatching(it) }
        }
    }
}
