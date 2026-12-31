// An alert posted again from what was kept aside must not go over a newer one that the poster has not built yet.

package com.itoolverse.sabsorted.messaging.alert

private const val MOST_KEPT = 25

/**
 * [alerts], remembering the newest alert given under each tag. Everyone posts and updates through this; whoever
 * holds an alert to post it again later does that with [again].
 */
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
        keep(alert)
        alerts.postMissed(alert, done)
    }

    override fun update(alert: NewAlert) {
        keep(alert)
        alerts.update(alert)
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
     * [MessageAlerts.update] with the newest known of [alert]. No lock is held over it, so that nothing new ever
     * waits for this: one given meanwhile is updated after.
     */
    fun again(alert: NewAlert) {
        var given = latest(alert.key) ?: alert
        do {
            alerts.update(given)
            val newer = latest(alert.key)?.takeIf { it !== given }
            given = newer ?: given
        } while (newer != null)
    }

    private fun latest(key: AlertKey) = synchronized(newest) { newest[key.tag] }

    private fun forget(key: AlertKey) {
        synchronized(newest) { newest.remove(key.tag) }
    }

    // Kept before it is passed on, so that whatever is passed on after an older one is seen by [again].
    private fun keep(alert: NewAlert) =
        synchronized(newest) {
            newest.remove(alert.key.tag)
            newest[alert.key.tag] = alert
            if (newest.size > MOST_KEPT) newest.remove(newest.keys.first())
        }
}
