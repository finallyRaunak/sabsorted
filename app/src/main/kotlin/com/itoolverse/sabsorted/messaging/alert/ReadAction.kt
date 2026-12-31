// "Mark read" of an alert, and what every way of dealing with an alert has in common.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.orNull
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer

/** Marks one received message as read in Android's store. `seen` is the poster's to write. */
class ReadAction(
    private val messages: MessageStore,
    private val access: SmsAccess,
) {
    /** True when the store holds it as read. False, too, when the id is another message's by now. */
    suspend fun mark(key: AlertKey.Row): Boolean =
        orNull {
            val rows = if (access.isReady()) messages.read(listOf(key.ref)) as? StoreAnswer.Rows else null
            val shown = rows?.value?.firstOrNull { it.dateMs == key.arrivedMs && it.box.isIncoming }
            when {
                shown == null -> {
                    false
                }

                shown.isRead -> {
                    true
                }

                else -> {
                    // By its print, so that a message that takes the id meanwhile is left as it is.
                    val handle = MessageHandle(key.ref, printsOf(shown, OwnNumbers()).exact)
                    (messages.setRead(listOf(handle), true, OwnNumbers()) as? StoreAnswer.Rows)?.value == 1
                }
            }
        } == true
}

/**
 * An alert that was tapped, swiped or answered. [dismissed] is the poster's, which notes the message as alerted;
 * [forget] and [drop] are those of the lock watch and of the Reply button's SIM, and [forgetNewest] is
 * [NewestAlerts.forget].
 */
class AlertSettling(
    private val dismissed: (tag: String, heard: Long) -> Unit,
    private val forget: (AlertKey) -> Unit,
    private val drop: (tag: String) -> Unit,
    private val forgetNewest: (AlertKey) -> Unit,
) {
    fun settle(want: AlertWant) {
        runCatching { dismissed(want.tag, want.heard) }
        want.key?.let { runCatching { forget(it) } }
        runCatching { drop(want.tag) }
        want.key?.let { runCatching { forgetNewest(it) } }
    }
}
