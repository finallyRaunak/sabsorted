// Whether a notice is not to be fetched, as it is being deleted for good (DATA-22, step 2a).

package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer

class BeingDeleted(
    private val databases: DatabaseAccess,
    private val store: MessageStore,
    private val ownNumbers: suspend () -> OwnNumbers,
) {
    /**
     * By the message and not the id alone: an item stays open for a while after its row is gone, and a new
     * message can be given that id. A database that is not to be had counts as no.
     */
    @Suppress("ReturnCount") // Each early answer is plain.
    suspend fun at(
        kind: MessageKind,
        providerId: Long,
    ): Boolean {
        val prints = databases.user { it.removals().openPrints(kind, providerId) }.orEmpty()
        if (prints.isEmpty()) return false
        val ref = MessageRef(kind, providerId)
        // A store that does not answer leaves it being deleted: it is asked again at the next pass.
        val read = store.read(listOf(ref)) as? StoreAnswer.Rows ?: return true
        val own = ownNumbers()
        return read.value.any { message -> message.ref == ref && prints.any { isPrintOf(it, message, own) } }
    }
}
