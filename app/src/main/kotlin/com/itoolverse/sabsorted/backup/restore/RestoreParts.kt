// What a restore is made of, so that the app wires it and a test gives stand-ins.

package com.itoolverse.sabsorted.backup.restore

import androidx.sqlite.SQLiteDriver
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.UnmatchedNotes
import java.io.File

internal const val SPARE_BYTES = 100L * 1024 * 1024

/** The phone a restore writes to. */
@Suppress("LongParameterList") // One for each thing asked of the phone.
class RestorePhone(
    val store: MessageStore,
    val adding: AddingStore,
    val access: SmsAccess,
    val clock: PhoneClock,
    val formatter: NumberFormatter,
    val ownNumbers: suspend () -> OwnNumbers,
    /** Of the disk the messages and the working file are stored on. */
    val freeBytes: () -> Long,
    /** Left free, so that the phone is never filled and a new message can still be saved. */
    val spareBytes: Long = SPARE_BYTES,
) {
    /** Whether [bytes] more can be written and the spare stays free. */
    fun hasRoom(bytes: Long = 0) = freeBytes() - bytes >= spareBytes
}

/** Our own data and those who write it. */
@Suppress("LongParameterList") // One for each thing read or written.
class RestoreData(
    val databases: DatabaseAccess,
    val writer: MessageWriter,
    /** Sorts anew the rows that the rules of now have not been tried on. */
    val rebuild: suspend () -> PassEnd,
    val lock: WriterLock,
    val catchUp: CatchUp,
    /** Unlinks the notes of messages that are gone, and brings rows up to the store. */
    val lightPass: suspend () -> PassEnd,
    /** Looks once more for the messages of the notes that wait. */
    val unmatched: suspend () -> PassEnd,
    val phoneState: PhoneStateRepository,
    val settings: SettingsRepository,
)

@Suppress("LongParameterList") // One for each thing around a run.
class RestoreHost(
    val files: RestoreFiles,
    val locks: Locks,
    /** In no-backup storage, for the working files alone. */
    val folder: File,
    val driver: SQLiteDriver,
    /** A text as an XML file can hold it. */
    val xmlKeeps: (String) -> String,
    /** Has [Restores.goOn] run. */
    val schedule: () -> Unit,
    /**
     * Runs the block with no backup running and none starting. Whatever makes a restore RUNNING is done inside it,
     * as a backup would otherwise hold half of the restore. The block takes no lock that a backup's holder waits for.
     */
    val withBackupStopped: suspend (suspend () -> Unit) -> Unit,
    /** Has the restore tried again once storage is not low. Longer each time, by [waitsBefore]. */
    val waitForRoom: (waitsBefore: Int) -> Unit,
    /** Takes back a wait that is pending, which was for another restore. */
    val dropRoomWait: () -> Unit,
    val refreshAlerts: suspend () -> Unit,
)
