package com.itoolverse.sabsorted.backup.run

import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.backup.BrokenStore
import com.itoolverse.sabsorted.backup.FakeContent
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.StoredUnsentStates
import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.KeyFile
import com.itoolverse.sabsorted.backup.file.KeyMaker
import com.itoolverse.sabsorted.backup.file.KeyState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.db.openDerived
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.settings.SettingsUnavailable
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.time.ZoneId
import java.time.ZoneOffset

internal const val DAY = 24L * 60 * 60 * 1_000
internal const val START = 1_800_000_000_000L

class FakeSettings : SettingsRepository {
    private val values = MutableStateFlow(AppSettings())

    /** The file cannot be read. */
    var isUnreadable = false
    override val settings: Flow<AppSettings> = values.onEach { if (isUnreadable) throw SettingsUnavailable() }

    override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
        values.value = change(values.value)
        return true
    }
}

class FakeScheduler : BackupScheduler {
    var scheduled = 0
    var again = 0

    override fun schedule() {
        scheduled++
    }

    override fun again() {
        again++
    }
}

class MemoryNotes : BackupNotes {
    override val counts = MutableStateFlow(RunCounts())

    override fun write(counts: RunCounts) {
        this.counts.value = counts
    }
}

/** A key that takes no time, from the passphrase's length alone. */
class QuickKeys : KeyMaker {
    override var canDerive = true

    override fun derive(
        passphrase: CharArray,
        salt: ByteArray,
        settings: Argon2Settings,
    ): BackupKey {
        val bytes = ByteArray(32) { passphrase.size.toByte() }
        passphrase.fill('\u0000')
        return BackupKey(salt, settings, bytes)
    }
}

/** The key file in memory: [isNeverOn] and [isLost] are the two states that hold no set. */
class FakeKeyFile : KeyFile {
    var protection: Protection = Protection.None

    /** Told once, after the next look at the state. */
    var afterState: (() -> Unit)? = null
    var isNeverOn = false
    var isLost = false
    var isReadOnly = false

    override fun state(): KeyState {
        val state =
            when {
                isNeverOn -> KeyState.NEVER_ON
                isLost -> KeyState.LOST
                protection is Protection.Passphrase -> KeyState.PROTECTED
                else -> KeyState.OPEN
            }
        afterState?.also { afterState = null }?.invoke()
        return state
    }

    override fun read() = protection.takeUnless { isNeverOn || isLost }

    override fun write(protection: Protection): Boolean {
        if (isReadOnly) return false
        this.protection = protection
        isNeverOn = false
        isLost = false
        return true
    }
}

/**
 * A phone: its store, folder, key file and user.db on disk. [start] is a new process, which has only what was
 * saved.
 */
class BackupWorld : ExternalResource() {
    private val temporary = TemporaryFolder()
    val store = FakeMessageStore()
    val reading = BrokenStore(store)
    val content = FakeContent()
    val folder = FakeFolder()
    val settings = FakeSettings()
    val spool get() = temporary.root.resolve("spool")
    val phone = FakePhoneState()
    val alerts = FakeMessageAlerts()
    val notes = MemoryNotes()
    var now = START

    /** Told at each look at the time. */
    var onNow: () -> Unit = {}
    var hasRole = true
    var ownNumbers = OwnNumbers()

    /** Null makes the count of the messages that were not saved fail. */
    var notSaved: Int? = 2
    var notSavedFails: (() -> Exception)? = null

    var driver = CrashingDriver()
        private set
    private var opened: UserDatabase? = null
    private var derived: DerivedDatabase? = null
    lateinit var databases: OpenDatabases
        private set
    lateinit var parts: RunnerParts
        private set
    lateinit var runner: StepBackupRunner
        private set
    val keyFile = FakeKeyFile()

    override fun before() {
        temporary.create()
        // A phone with no message makes no backup.
        messages(1)
        start()
    }

    override fun after() {
        opened?.close()
        derived?.close()
        temporary.delete()
    }

    fun start() {
        opened?.close()
        derived?.close()
        derived = null
        driver = CrashingDriver()
        val user = openUser(temporary.root.resolve("user.db").path, driver)
        opened = user
        folder.step = { if (driver.died) throw Died() }
        databases = OpenDatabases({ user }, ::derivedDatabase)
        val phoneContent =
            PhoneContent(
                reading,
                content,
                StoredUnsentStates(databases),
                { ownNumbers },
                spool,
            )
        parts =
            RunnerParts(
                databases,
                phoneContent,
                folder,
                keyFile,
                object : SmsAccess {
                    override fun isReady() = hasRole
                },
                settings,
                notes,
                BackupAlerts({ alerts }, phone),
                Locks(),
                object : PhoneClock {
                    override fun nowMs() = now.also { onNow() }

                    override fun zone(): ZoneId = ZoneOffset.UTC
                },
                "1.0.0",
                {
                    notSavedFails?.let { throw it() }
                    checkNotNull(notSaved) { "made-up failure" }
                },
            )
        runner = StepBackupRunner(parts, Dispatchers.Unconfined)
    }

    private fun derivedDatabase() =
        derived ?: openDerived(temporary.root.resolve("derived.db").path, driver).also { derived = it }

    /** As the first import notes it when it has read all. */
    fun finishImport() = runBlocking { derivedDatabase().dao().putState(SyncKey.IMPORT_FINISHED, "1") }

    fun messages(count: Int) {
        store.clear()
        repeat(count) { store.add(storedSms(id = it + 1L, body = "Made-up message ${it + 1}")) }
    }

    /** The operation and state of a restore of [uri], as its lane saves them. */
    fun restoreOf(
        uri: String,
        hash: String,
        state: OperationState,
        error: String? = null,
    ) = db { db ->
        db.useWriterConnection { connection ->
            val code = error?.let { "'$it'" } ?: "NULL"
            val operation =
                "INSERT OR REPLACE INTO operation (id, type, state, created_at, updated_at, attempts, error_code) " +
                    "VALUES (9, 'RESTORE', '${state.name}', 0, 0, 0, $code)"
            connection.usePrepared(operation) { it.step() }
            val restore =
                "INSERT OR REPLACE INTO restore_state (operation_id, source, file_uri, header_hash, " +
                    "with_settings, messages_only, added, skipped, blocked_senders) " +
                    "VALUES (9, 'BACKUP', '$uri', '$hash', 0, 0, 0, 0, 0)"
            connection.usePrepared(restore) { it.step() }
        }
    }

    fun remove(id: Long) = store.remove(MessageRef(MessageKind.SMS, id))

    fun run(reason: RunReason = RunReason.ASKED): RunEnd = runBlocking { runner.run(reason) }

    /** A backup made a day after the one before. */
    fun nextDay(reason: RunReason = RunReason.ASKED): RunEnd {
        now += DAY
        return run(reason)
    }

    fun <T> db(work: suspend (UserDatabase) -> T): T = runBlocking { databases.requireUser(work) }

    fun write(work: suspend (UserDatabase) -> Unit) = db { db -> db.withWriteTransaction { work(db) } }

    fun records() = db { it.backups().all() }

    fun operation() = db { it.backups().operation() }

    fun told() = runBlocking { phone.state.first().backupTold }

    /** Each record of the file at [uri], which has to be whole. */
    fun read(
        uri: String,
        unlock: Unlock = Unlock.None,
    ): List<BackupRecord> {
        val found = mutableListOf<BackupRecord>()
        val bytes = checkNotNull(folder.files[uri]).bytes
        val end = runBlocking { BackupReader().read({ ByteArrayInputStream(bytes) }, unlock) { found += it } }
        check(end is ReadEnd.Complete)
        return found
    }

    fun newest() = checkNotNull(records().last { it.verifiedAt != null }.uri)
}
