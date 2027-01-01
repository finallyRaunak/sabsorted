// What removal is made from.

package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.RemovingStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import kotlinx.coroutines.CoroutineScope

/** The phone's clock, and time since boot number [bootCount]. Those [ClockWatch] is given. */
class PhoneTime(
    val nowMs: () -> Long,
    val elapsedMs: () -> Long,
    val bootCount: () -> Int,
)

@Suppress("LongParameterList") // What removal reads, writes and asks.
class RemovalParts(
    val databases: DatabaseAccess,
    val store: MessageStore,
    val removing: RemovingStore,
    val access: SmsAccess,
    val phoneState: PhoneStateRepository,
    val settings: SettingsRepository,
    val ownNumbers: suspend () -> OwnNumbers,
    val writerLock: WriterLock,
    val decisionLock: DecisionLock,
    val catchUp: CatchUp,
    val locks: Locks,
    val downloads: DownloadEnder,
    val sends: RemovalSends,
    val removeAlert: (AlertKey) -> Unit,
    val backups: BackupPause,
    /** Whether a restore or import is not finished. */
    val isRestoring: suspend () -> Boolean,
    val clock: ClockWatch,
    val time: PhoneTime,
    /** Moves messages to the recycle bin, as the person would. */
    val bin: suspend (List<MessageHandle>) -> Unit,
    /** Drops the words of removed messages from the search index. */
    val tidyIndex: suspend () -> Unit,
    /** The application's, for the work of a start. */
    val scope: CoroutineScope,
)
