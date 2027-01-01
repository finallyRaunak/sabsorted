// What a backup says of a message that has not gone out: whether it surely failed, or that cannot be told.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isPrintOf
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.SendState

fun interface UnsentStates {
    suspend fun of(
        message: StoredMessage,
        ownNumbers: OwnNumbers,
    ): FileSendState
}

/** By our send records. Without one, or with a database that cannot be read, nothing is known. */
class StoredUnsentStates(
    private val databases: DatabaseAccess,
) : UnsentStates {
    override suspend fun of(
        message: StoredMessage,
        ownNumbers: OwnNumbers,
    ): FileSendState {
        val found = databases.user { it.backups().sendsAt(message.ref.kind, message.ref.id) }.orEmpty()
        // An id can be given to another message, so the content has to fit too.
        val states = found.filter { isPrintOf(it.exactPrint, message, ownNumbers) }.mapTo(HashSet()) { it.state }
        val isOpen = SendState.SENDING in states || SendState.UNKNOWN in states
        val isFailed = SendState.FAILED in states || SendState.UNDO_WAIT in states
        return if (isFailed && !isOpen) FileSendState.FAILED else FileSendState.UNKNOWN
    }
}
