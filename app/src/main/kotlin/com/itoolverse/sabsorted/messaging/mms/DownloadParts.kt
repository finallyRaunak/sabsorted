// What fetching a picture message is made from.

package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.UniqueWork
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.receive.BoundedCheck
import com.itoolverse.sabsorted.messaging.receive.Heard
import com.itoolverse.sabsorted.messaging.receive.ReceiveParts
import kotlinx.coroutines.sync.Mutex

/** The settings that fetching reads. */
data class DownloadChoices(
    val isAutomatic: Boolean,
    val isAllowedRoaming: Boolean,
)

/** [choices] is null when the settings cannot be read, and nothing is then fetched by itself. */
@Suppress("LongParameterList") // What fetching is made from.
class DownloadParts(
    val databases: DatabaseAccess,
    val store: FetchedStore,
    val pictures: PictureStore,
    val messages: MessageStore,
    val port: MmsPort,
    val files: MmsFiles,
    val access: SmsAccess,
    val receiving: ReceiveParts,
    val choices: suspend () -> DownloadChoices?,
    val writerLock: WriterLock,
    val ownNumbers: suspend () -> OwnNumbers,
    val work: UniqueWork,
    val clock: () -> Long = System::currentTimeMillis,
    /** A message was written for a notice, and the person's notes were moved to it. */
    val stored: suspend (MessageRef) -> Unit,
    /** Whether "Delete forever" is at work on the notice with this id: then no operation is made for it. */
    val isBeingDeleted: suspend (Long) -> Boolean = { false },
    /** One for the process, taken before the writer lock and never held while Android fetches. */
    val lock: Mutex = processLock,
    val checks: BoundedCheck = BoundedCheck(),
    /** What this process noted of an alert as it was posted; null where it noted nothing. */
    val heard: (AlertKey) -> Heard? = { null },
) {
    companion object {
        val processLock = Mutex()
    }
}
