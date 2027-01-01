package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.fake.FakeImports
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.NO_HOOK
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.repository.StoredMessageRepository
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.Arrivals
import com.itoolverse.sabsorted.data.sync.ContactChanges
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.MessageSorting
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.OwnNumberChange
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.SenderFactsReader
import com.itoolverse.sabsorted.data.sync.WriteResult
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.WordSpamRule
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import java.io.File

const val DERIVED = "derived.db"
const val USER = "user.db"
private const val MINUTE = 60_000L
private const val REPLACE_LIMIT_MS = 5_000L

/** A store, a keeper over files of its own, and every part that reaches the databases through it. */
class KeeperWorld(
    private val pageSize: Int = 500,
) : ExternalResource() {
    private val temporary = TemporaryFolder()
    private var ids = 0

    val store = FakeMessageStore()
    val phone = FakePhone()

    /** Runs when the writer of pages asks whether it may read messages. */
    var onAccess: () -> Unit = {}
    private val access =
        object : SmsAccess {
            override fun isReady() = phone.isReady().also { onAccess() }
        }
    val settings = FakePhoneState()

    /** Runs when a catch-up asks about the SIMs, before it places any row. */
    var onSimsAsked: suspend () -> Unit = {}
    private val sims =
        object : SimCards by phone {
            override suspend fun anyAbroad() = phone.anyAbroad().also { onSimsAsked() }
        }

    /** Stands in for the parser's trial of a word rule where set. */
    var tries: ((WordSpamRule, String?, String) -> RuleTrial)? = null

    /** Runs before each full sort. */
    var beforeSort: suspend () -> Unit = {}

    lateinit var faults: FaultyDriver
        private set
    lateinit var keeper: DatabaseKeeper
        private set
    lateinit var lock: WriterLock
        private set
    lateinit var catchUp: CatchUp
        private set
    lateinit var decisions: DecisionWriter
        private set
    lateinit var repo: StoredDecisionRepository
        private set
    lateinit var writer: MessageWriter
        private set
    lateinit var import: FirstImport
        private set
    lateinit var cleaner: IndexCleaner
        private set
    lateinit var contacts: ContactChanges
        private set
    lateinit var sync: MessageSync
        private set
    lateinit var rebuild: Rebuild
        private set
    lateinit var startup: DataStartup
        private set
    val imports = FakeImports()
    lateinit var lists: StoredMessageRepository
        private set

    private val folder: File get() = temporary.root.resolve("databases")

    override fun before() {
        temporary.create()
        open()
    }

    override fun after() {
        keeper.close()
        temporary.delete()
    }

    private fun open() {
        faults = FaultyDriver()
        keeper =
            DatabaseKeeper(
                folder = folder,
                damagedFolder = temporary.root.resolve("damaged"),
                phoneState = settings,
                clock = phone::nowMs,
                newGenerationId = { "made-up-${++ids}" },
                driver = faults,
            )
        wire()
    }

    private fun wire() {
        val own: suspend () -> OwnNumbers = {
            val saved = settings.state.first()
            saved.toOwnNumbers()
        }
        lock = WriterLock()
        catchUp = CatchUp(keeper, lock, sims, phone)
        val countries = Countries(settings, phone)
        decisions = DecisionWriter(keeper, store, countries, phone, own, phone, DecisionLock())
        repo = StoredDecisionRepository(keeper, decisions, catchUp, NO_HOOK) {}
        val sorting =
            MessageSorting(
                SenderFactsReader(phone, store, phone, own),
                countries,
                own,
                phone,
                { message, facts ->
                    runBlocking { beforeSort() }
                    MessageSorter().sort(message, facts)
                },
                { rule, sender, text ->
                    tries?.invoke(rule, sender, text) ?: MessageSorter().tryRule(rule, sender, text)
                },
            )
        writer =
            MessageWriter(keeper, store, access, lock, catchUp, decisions, sorting, countries, phone, own, phone)
        import = FirstImport(store, keeper, writer, phone, pageSize)
        cleaner = IndexCleaner(keeper)
        contacts = ContactChanges(phone, keeper, lock, phone, own)
        rebuild = Rebuild(store, keeper, writer)
        val arrivals = Arrivals(store, writer, keeper, lock, contacts, phone)
        val pass = LightPass(store, keeper, writer, arrivals, lock, catchUp, phone, own, phone)
        sync = MessageSync(pass, contacts, arrivals, store, rebuild)
        val renaming = OwnNumberChange({ null }, settings, store, keeper, lock, countries, phone)
        startup =
            DataStartup(keeper, access, lock, renaming, catchUp, sync, contacts, imports, rebuild, cleaner)
        lists =
            StoredMessageRepository(
                keeper,
                store,
                phone,
                phone,
                countries,
                own,
                importProgress = flowOf(ImportProgress.NotStarted),
            )
    }

    /** From here on a decision is saved and nothing else: no catch-up follows it. Until the next process. */
    fun stopCatchUp() {
        val none = OpenDatabases({ error("not there") }, { error("not there") })
        none.userThere = false
        repo = StoredDecisionRepository(keeper, decisions, CatchUp(none, lock, sims, phone), NO_HOOK) {}
    }

    /** The rows of these messages are written anew, so that word rules added since are tried. */
    suspend fun sortAgain(vararg ids: Long) {
        val messages = ids.map { checkNotNull(lateMessage(it)) }
        check(writer.write(messages, Origin.REBUILD) == WriteResult.WRITTEN)
    }

    /** A new process on the files as they are. */
    fun restart() {
        keeper.close()
        open()
    }

    /** derived.db is gone when the next process starts. */
    fun loseDerived() {
        keeper.close()
        folder
            .listFiles()
            .orEmpty()
            .filter { it.name.startsWith(DERIVED) }
            .forEach { it.delete() }
        open()
    }

    /** The files of both databases as they are now. */
    fun save(): Map<String, ByteArray> {
        keeper.close()
        val saved = folder.listFiles().orEmpty().associate { it.name to it.readBytes() }
        open()
        return saved
    }

    fun restore(saved: Map<String, ByteArray>) {
        keeper.close()
        folder.listFiles().orEmpty().forEach { it.delete() }
        saved.forEach { (name, bytes) -> folder.resolve(name).writeBytes(bytes) }
        open()
    }

    /** Damage is met in [file] now, and it is replaced. */
    suspend fun replace(file: String) {
        faults.damage(file)
        if (file == USER) keeper.user { it.dao().info() } else keeper.derived { it.dao().count() }
        check(!faults.isWaiting(file)) { "no damage was met" }
        // One that observes may still have to let go of the old one.
        withTimeout(REPLACE_LIMIT_MS) {
            while ((if (file == USER) keeper.user { } else keeper.derived { }) == null) delay(1)
        }
    }

    /** Message [id] from [sender], in the store; a higher id is a minute newer. */
    fun message(
        id: Long,
        sender: Int = 1,
        body: String = "Made-up note $id.",
    ): StoredMessage =
        storedSms(
            id = id,
            address = phoneSender(sender),
            body = body,
            dateMs = MADE_UP_TIME + id * MINUTE,
            threadId = sender.toLong(),
        ).also { store.add(it) }

    fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

    suspend fun lateMessage(id: Long): StoredMessage? =
        (store.read(listOf(ref(id))) as? StoreAnswer.Rows)?.value?.singleOrNull()

    fun key(sender: Int) = checkNotNull(KeyMaker(phone, OwnNumbers()).senderKey(phoneSender(sender), "IN")).value

    fun handle(message: StoredMessage) = MessageHandle(message.ref, printsOf(message, OwnNumbers()).exact)

    suspend fun rows(): List<MessageRow> = checkNotNull(keeper.derived { it.dao().allRows(0, Int.MAX_VALUE) })

    suspend fun rowOf(id: Long): MessageRow = rows().single { it.providerId == id }

    suspend fun noteAt(id: Long): MessageDecisionRow? =
        checkNotNull(keeper.user { it.dao().notesAt(MessageKind.SMS, listOf(id)) }).singleOrNull()
}
