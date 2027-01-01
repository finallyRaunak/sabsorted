package com.itoolverse.sabsorted.backup.restore

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileParty
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.PRINT_RECIPE
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.sync.UnmatchedNotes
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import org.junit.runner.Description
import org.junit.runners.model.Statement

internal const val TIME = 1_700_000_000_000L
internal const val FILE_URI = "made-up:backup"

/** A file that is a list of records. [damagedAfter] cuts it there, with that many whole messages. */
internal class FakeFile(
    val records: List<BackupRecord>,
    val id: ByteArray = byteArrayOf(1, 2, 3),
    val damagedAfter: Int? = null,
)

internal class FakeFiles : RestoreFiles {
    var file = FakeFile(emptyList())

    /** Reads a real file in the place of the list, where set. */
    var real: ((FileToRestore) -> RecordSource)? = null

    /** Reads of the file so far, and what happens at each. */
    var reads = 0
    var onRead: (read: Int) -> Unit = {}
    var forgotten = 0

    override fun open(
        file: FileToRestore,
        unlock: Unlock,
    ): RecordSource {
        real?.let { return it(file) }
        if (needsKey && unlock == Unlock.None) throw BackupFileException(FileProblem.WRONG_PASSPHRASE_OR_DAMAGED)
        val opened = this.file
        return object : RecordSource {
            override val id = opened.id

            override suspend fun each(take: suspend (BackupRecord) -> Unit): ReadEnd {
                onRead(++reads)
                val now = this@FakeFiles.file
                now.records.forEach { take(it) }
                val messages = now.records.count { it is BackupRecord.Sms || it is BackupRecord.Mms }
                return now.damagedAfter?.let { ReadEnd.Damaged(it, emptyMap()) }
                    ?: ReadEnd.Complete(messages, emptyMap())
            }
        }
    }

    /** Whether the file has a passphrase, and whether the phone can still unwrap what it kept. */
    var isProtected = false
    var canUnwrap = true

    /** Whether the phone can keep a key at all. */
    var canWrap = true

    /** As a real protected file: it then opens only with something that unlocks it. */
    var needsKey = false

    /** The wrapped keys there are on the phone. */
    val keys = mutableSetOf<Byte>()
    private var lastKey: Byte = 0

    override fun keyOf(
        file: FileToRestore,
        unlock: Unlock,
    ): BackupKey? = if (isProtected) BackupKey(ByteArray(1), Argon2Settings.DEFAULT, ByteArray(1)) else null

    override fun wrap(key: BackupKey): ByteArray? = if (canWrap) byteArrayOf((++lastKey).also(keys::add)) else null

    override fun unwrap(kept: ByteArray): BackupKey? =
        keyOf(FileToRestore(RestoreSource.BACKUP, FILE_URI), Unlock.None)
            .takeIf { canUnwrap && kept.single() in keys }

    override fun dropKeys(kept: ByteArray?) {
        keys.retainAll(setOfNotNull(kept?.single()))
    }

    override fun forget(unlock: Unlock) {
        forgotten++
    }
}

internal class FakeSettings : SettingsRepository {
    override val settings = MutableStateFlow(AppSettings())

    var isSaved = true

    override suspend fun update(change: (AppSettings) -> AppSettings): Boolean {
        if (isSaved) settings.value = change(settings.value)
        return isSaved
    }
}

/** A phone with a store and our databases, and a file to restore. [restart] is a new process. */
internal class RestoreWorld : ExternalResource() {
    val sync = SyncWorld()
    private val folder = TemporaryFolder()
    val files = FakeFiles()
    val settings = FakeSettings()
    lateinit var adding: FakeAddingStore
    lateinit var locks: Locks
    lateinit var engine: RestoreEngine
    var free = Long.MAX_VALUE

    /** Of the working files, from the next [restart]. */
    var driver: SQLiteDriver = BundledSQLiteDriver()

    /** Runs each time a restore asks for the time. */
    var onNow: () -> Unit = {}

    /** What the look for the waiting notes' messages answers, where set, in the place of looking. */
    var unmatchedEnd: PassEnd? = null

    /** As [unmatchedEnd], for the light pass. */
    var lightPassEnd: PassEnd? = null

    /** What the person does right after the rows were sorted anew. */
    var afterRebuild: suspend () -> Unit = {}
    var scheduled = 0
    var backupsStopped = 0

    /** Runs as backups are let go on again. */
    var onBackupFree: suspend () -> Unit = {}

    /** The waits for storage asked for, by the number of those before each. */
    val roomWaits = mutableListOf<Int>()
    var roomWaitsDropped = 0

    val scratchFolder get() = folder.root

    // The databases and the store are there before this starts, and gone after it ends.
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement = sync.apply(super.apply(base, description), description)

    override fun before() {
        folder.create()
        adding = FakeAddingStore(sync.store) { sync.phone.ready }
        start()
    }

    override fun after() {
        folder.delete()
    }

    fun restart() {
        sync.restart()
        start()
    }

    private fun start() {
        locks = Locks()
        val own: suspend () -> OwnNumbers = {
            sync.phoneState.state
                .first()
                .toOwnNumbers()
        }
        val clock =
            object : PhoneClock by sync.phone {
                override fun nowMs() = sync.phone.nowMs().also { onNow() }
            }
        val phone =
            RestorePhone(sync.store, adding, sync.phone, clock, sync.phone, own, freeBytes = { free })
        val data =
            RestoreData(
                sync.databases,
                sync.writer,
                rebuild = { sync.rebuild.run().also { afterRebuild() } },
                sync.lock,
                sync.catchUp,
                lightPass = { lightPassEnd ?: sync.pass.run() },
                unmatched = {
                    unmatchedEnd
                        ?: UnmatchedNotes(sync.store, sync.databases, sync.writer, sync.phone, own).tryAgain()
                },
                sync.phoneState,
                settings,
            )
        val host =
            RestoreHost(
                files,
                locks,
                folder.root,
                driver,
                xmlKeeps = ::keptByXml,
                schedule = { scheduled++ },
                withBackupStopped = { work ->
                    backupsStopped++
                    work()
                    onBackupFree()
                },
                waitForRoom = { roomWaits += it },
                dropRoomWait = { roomWaitsDropped++ },
                refreshAlerts = {},
            )
        engine = RestoreEngine(phone, data, host, Dispatchers.Unconfined)
    }

    fun file(vararg records: BackupRecord) {
        files.file = FakeFile(listOf(manifest()) + records)
    }

    suspend fun look(source: RestoreSource = RestoreSource.BACKUP): Looked {
        sync.phone.now++
        return engine.look(FileToRestore(source, FILE_URI), Unlock.None)
    }

    suspend fun counts(source: RestoreSource = RestoreSource.BACKUP) = (look(source) as Looked.Ready).counts

    /** Agreed to and run. */
    suspend fun restore(
        source: RestoreSource = RestoreSource.BACKUP,
        withSettings: Boolean = false,
        messagesOnly: Boolean = false,
    ) {
        check(engine.begin(look(source), withSettings, messagesOnly))
        engine.goOn()
    }

    suspend fun state(): OperationState? = lastOperation()?.state

    suspend fun problem(): String? = lastOperation()?.errorCode

    // By the time it was begun, as ids are random: [look] moves the clock on.
    private suspend fun lastOperation() =
        sync.user
            .restores()
            .all()
            .mapNotNull { sync.user.sends().operation(it.operationId) }
            .maxByOrNull { it.createdAt }

    suspend fun lastState() =
        checkNotNull(
            sync.user
                .restores()
                .state(checkNotNull(lastOperation()).id),
        )

    suspend fun messages(): List<StoredMessage> {
        val refs =
            MessageKind.entries.flatMap { kind ->
                (sync.store.stubs(kind, Long.MIN_VALUE, Int.MAX_VALUE) as StoreAnswer.Rows).value.map { it.ref }
            }
        return sync.stored(*refs.toTypedArray())
    }

    /** What is on the phone, whatever ids it has. */
    suspend fun phoneContent(): List<String> =
        messages()
            .map { message ->
                listOf(
                    message.ref.kind,
                    message.box,
                    message.parties.map { "${it.role} ${it.address}" },
                    message.body,
                    message.dateMs,
                    message.subject,
                    message.parts.map { "${it.index} ${it.contentType} ${it.text} ${it.byteLength} ${it.sha256}" },
                ).toString()
            }.sorted()

    suspend fun noteOf(ref: MessageRef) = sync.noteAt(ref)

    fun run(test: suspend RestoreWorld.() -> Unit) = runBlocking { test() }
}

/** What XML 1.0 can hold, the rest replaced, as the XML lane does. */
internal fun keptByXml(text: String): String =
    text
        .codePoints()
        .toArray()
        .joinToString("") { code ->
            val isKept =
                code == 0x9 || code == 0xA || code == 0xD || code in 0x20..0xD7FF || code in 0xE000..0xFFFD ||
                    code >= 0x10000
            if (isKept) String(Character.toChars(code)) else "\uFFFD"
        }

internal fun manifest(recipe: Int = PRINT_RECIPE) = BackupRecord.Manifest(TIME, "made-up", 1, recipe)

@Suppress("LongParameterList") // Every value has a default, so a test names only what it is about.
internal fun sms(
    n: Int,
    body: String = "Made-up message $n",
    address: String? = phoneSender(1),
    date: Long = TIME + n * 1_000,
    box: FileBox = FileBox.INBOX,
    read: Boolean = true,
    sendState: FileSendState? = null,
) = BackupRecord.Sms(n, address, body, date, null, box, read, null, null, sendState)

internal fun picturePart(
    index: Int,
    bytes: ByteArray,
    type: String = "image/jpeg",
) = FilePart(index, type, "photo.jpg", null, bytes.size.toLong())

internal fun text(
    index: Int,
    text: String,
) = FilePart(index, "text/plain", null, text, null)

@Suppress("LongParameterList") // Every value has a default, so a test names only what it is about.
internal fun mms(
    n: Int,
    parts: List<FilePart>,
    from: String = phoneSender(1),
    date: Long = TIME + n * 1_000,
    box: FileBox = FileBox.INBOX,
    subject: String? = null,
) = BackupRecord.Mms(
    n = n,
    addresses = listOf(FileParty("from", from)),
    date = date,
    dateSent = null,
    box = box,
    read = true,
    subject = subject,
    parts = parts,
    simSlot = null,
    simLabel = null,
    sendState = null,
    moreLeftOut = null,
    contentPrint = null,
    fingerprint = null,
    exactPrint = null,
)

internal fun chunk(
    n: Int,
    part: Int,
    bytes: ByteArray,
    chunk: Int = 0,
) = BackupRecord.Chunk(n, part, chunk, bytes)
