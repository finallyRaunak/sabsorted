// An alert posted again from what was kept aside must not go over a newer one that the poster has not built yet.

package com.itoolverse.sabsorted.messaging.alert

private const val MOST_KEPT = 25

private fun NewAlert.codeValues() =
    codes
        ?.codes
        .orEmpty()
        .map { it.value }

private fun NewAlert.marked(mark: AlertMark) =
    NewAlert(key, chatKey, sender, body, codes, channel, way, listDateMs, receivedElapsedMs, subId, content, mark)

/**
 * [alerts], remembering the newest alert given under each tag. Everyone posts and updates through this; whoever
 * holds an alert to post it again later does that with [again].
 */
@Suppress("TooManyFunctions") // The calls of MessageAlerts that carry an alert, and what is kept of each.
class NewestAlerts(
    private val alerts: MessageAlerts,
) : MessageAlerts by alerts {
    // In the order last given.
    private val newest = LinkedHashMap<String, NewAlert>()

    override fun post(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        keep(alert)
        alerts.post(alert, done)
    }

    override fun postMissed(
        alert: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        keepMissed(alert)
        alerts.postMissed(alert, done)
    }

    override fun update(alert: NewAlert) {
        keepUpdate(alert)?.let(::passOn)
    }

    override fun replace(
        old: AlertKey,
        new: NewAlert,
        done: (AlertEnd) -> Unit,
    ) {
        forget(old)
        keep(new)
        alerts.replace(old, new, done)
    }

    override fun remove(key: AlertKey) {
        forget(key)
        alerts.remove(key)
    }

    /**
     * [MessageAlerts.update] with the newest known of [alert]. No lock is held over an update, so that nothing new
     * ever waits for one: an alert given meanwhile is updated after.
     */
    fun again(alert: NewAlert) = passOn(latest(alert.key) ?: alert)

    private fun passOn(first: NewAlert) {
        var given = first
        do {
            alerts.update(given)
            val newer = latest(first.key)?.takeIf { it !== given }
            given = newer ?: given
        } while (newer != null)
    }

    private fun latest(key: AlertKey) = synchronized(newest) { newest[key.tag] }

    /** For an alert swiped, tapped or marked read: nothing of it is kept. */
    fun forget(key: AlertKey) {
        synchronized(newest) { newest.remove(key.tag) }
    }

    // The poster may never show a missed one, and one built from the store may lack the words of the alert that is
    // showing. So it takes a kept one's place only where it brings a code the kept one lacks.
    private fun keepMissed(alert: NewAlert) =
        synchronized(newest) {
            val kept = newest[alert.key.tag]
            if (kept == null || !kept.codeValues().containsAll(alert.codeValues())) keep(alert)
        }

    // One that lacks a code of the kept one is older than it: what is on the screen says more, and only a mark the
    // kept one has not got is taken from it. Null when there is nothing to pass on.
    private fun keepUpdate(alert: NewAlert): NewAlert? =
        synchronized(newest) {
            val kept = newest[alert.key.tag]
            val given =
                when {
                    kept == null || alert.codeValues().containsAll(kept.codeValues()) -> alert
                    alert.mark != AlertMark.NONE && kept.mark == AlertMark.NONE -> kept.marked(alert.mark)
                    else -> null
                }
            given?.also(::keep)
        }

    // Kept before it is passed on, so that whatever is passed on after an older one is seen by [again].
    private fun keep(alert: NewAlert) =
        synchronized(newest) {
            newest.remove(alert.key.tag)
            newest[alert.key.tag] = alert
            if (newest.size > MOST_KEPT) newest.remove(newest.keys.first())
        }
}
