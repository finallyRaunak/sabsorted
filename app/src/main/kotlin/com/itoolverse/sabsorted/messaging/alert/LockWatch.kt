// Text comes to the alerts that are showing when the phone is unlocked, and leaves them when the screen goes off.
// Nothing depends on it: an alert built on a locked phone is complete, and this runs only while the process does.

package com.itoolverse.sabsorted.messaging.alert

// The most of one app that Android shows.
private const val MOST_KEPT = 50

// Android drops what one app updates faster than about five a second.
private const val APART_MS = 250L

/**
 * [update], which is [NewestAlerts.again], changes a showing alert without a sound. [later] runs its work after
 * [APART_MS] or so, off the main thread if it can. Call [note] for every alert built, [forget] for one dismissed
 * or read, and [changed] when the phone was unlocked or its screen went off.
 */
class LockWatch(
    private val isShowing: (AlertKey) -> Boolean,
    private val update: (NewAlert) -> Unit,
    private val later: (delayMs: Long, work: () -> Unit) -> Unit,
) {
    private class Turn(
        val tag: String,
        val isSecondLook: Boolean = false,
    )

    // In the order first noted, the newest built of each.
    private val kept = LinkedHashMap<String, NewAlert>()
    private val turns = ArrayDeque<Turn>()
    private var isWaiting = false
    private var isTidyDue = false

    // On the thread that is about to post the alert, so Android is not asked anything here.
    fun note(alert: NewAlert) {
        if (alert.content == AlertContent.LAST_COPY) return
        val isDue =
            synchronized(kept) {
                kept[alert.key.tag] = alert
                (kept.size > MOST_KEPT && !isTidyDue).also { if (it) isTidyDue = true }
            }
        if (isDue) runCatching { later(APART_MS, ::tidy) }.onFailure { synchronized(kept) { isTidyDue = false } }
    }

    // One that is showing is never forgotten for another: with the bound passed, some are gone. Should every one
    // be listed all the same, the oldest go.
    private fun tidy() {
        val noted =
            synchronized(kept) {
                isTidyDue = false
                kept.values.toList()
            }
        for (alert in noted) {
            if (synchronized(kept) { kept.size <= MOST_KEPT }) return
            val isGone = runCatching { !isShowing(alert.key) }.getOrDefault(false)
            if (isGone) synchronized(kept) { kept.remove(alert.key.tag, alert) }
        }
        synchronized(kept) {
            while (kept.size > MOST_KEPT) kept.remove(kept.keys.first())
        }
    }

    fun forget(key: AlertKey) {
        synchronized(kept) { kept.remove(key.tag) }
    }

    /** Takes the place of a change still under way, at the same pace. */
    fun changed() {
        val isIdle =
            synchronized(kept) {
                turns.clear()
                // Codes first, and among each the newest: text left on a locked screen is worse than a late unlock.
                val inTurn = kept.values.reversed().sortedByDescending { it.isOfCode }
                inTurn.forEach { turns.add(Turn(it.key.tag)) }
                // Claimed here, under the lock, so that two threads never start two rounds.
                (!isWaiting).also { isWaiting = true }
            }
        if (isIdle) next()
    }

    private fun next() {
        val (turn, alert) =
            synchronized(kept) {
                isWaiting = false
                var found: Pair<Turn, NewAlert>? = null
                while (found == null && turns.isNotEmpty()) {
                    val turn = turns.removeFirst()
                    found = kept[turn.tag]?.let { turn to it }
                }
                found?.also { isWaiting = true }
            } ?: return
        // Whatever fails, the alert stays as it is and the rest have their turn.
        runCatching {
            if (isShowing(alert.key)) {
                update(alert)
            } else {
                // One just posted may not be listed yet, so it has a second look before it is dropped.
                synchronized(kept) {
                    // Not one noted since this look began.
                    if (turn.isSecondLook) {
                        kept.remove(
                            turn.tag,
                            alert,
                        )
                    } else {
                        turns.add(Turn(turn.tag, isSecondLook = true))
                    }
                }
            }
        }
        runCatching { later(APART_MS, ::next) }.onFailure { synchronized(kept) { isWaiting = false } }
    }
}
