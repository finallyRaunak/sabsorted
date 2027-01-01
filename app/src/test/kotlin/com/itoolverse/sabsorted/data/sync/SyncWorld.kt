package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.db.openDerived
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.FakeImports
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.IncomingMessage
import com.itoolverse.sabsorted.parser.MessageSorter
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SortResult
import com.itoolverse.sabsorted.parser.WordSpamRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import java.io.File

class FakePhoneState : PhoneStateRepository {
    var writable = true

    /** Saves allowed before one fails; then saving works again. */
    var savesBeforeFailure = Int.MAX_VALUE
    var saves = 0
        private set
    private val values = MutableStateFlow(PhoneState())
    override val state: Flow<PhoneState> = values

    fun forgetOwnNumbers() {
        values.value =
            values.value.copy(ownNumbers = emptyMap(), earlierOwnNumbers = emptySet(), ownNumbersUnfinished = false)
    }

    fun setCountries(countries: Map<Int, String>) {
        values.value = values.value.copy(simCountries = countries)
    }

    override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
        val isSaved = writable && savesBeforeFailure-- != 0
        saves++
        if (isSaved) values.value = change(values.value)
        return isSaved
    }
}

/**
 * A store, both databases on files of their own and the parts that write them. [restart] is a new process.
 * [sorted] counts the full sorts.
 */
class SyncWorld(
    private val pageSize: Int = 500,
) : ExternalResource() {
    private val folder = TemporaryFolder()

    val store = FakeMessageStore()
    val phone = FakePhone()
    val phoneState = FakePhoneState()

    var sorted = 0

    /** What the writer told of as just sorted. */
    val sortedRefs = mutableListOf<MessageRef>()

    /** Those of them that a rebuild wrote. */
    val rebuiltRefs = mutableListOf<MessageRef>()

    /** What sync asks to tell whether a code may still ring. */
    var floorMs: Long? = null
    val others = mutableSetOf<MessageRef>()
    var ringClock = 0L
    val facts = mutableListOf<SenderFacts>()

    /** Runs before each full sort, to change something meanwhile or to fail. */
    var beforeSort: suspend (IncomingMessage) -> Unit = {}

    /** The real parser, or a stand-in where the parser is not what is tested. */
    var parser: (IncomingMessage, SenderFacts) -> SortResult =
        { message, senderFacts -> MessageSorter().sort(message, senderFacts) }

    /** Stands in for the parser's trial of a word rule where set. */
    var tries: ((WordSpamRule, String?, String) -> RuleTrial)? = null

    val derivedFile: File get() = folder.root.resolve("derived.db")

    lateinit var senders: SenderFactsReader
        private set
    lateinit var driver: CrashingDriver
        private set
    lateinit var user: UserDatabase
        private set
    lateinit var derived: DerivedDatabase
        private set
    lateinit var databases: OpenDatabases
        private set
    lateinit var lock: WriterLock
        private set
    lateinit var catchUp: CatchUp
        private set
    lateinit var decisionLock: DecisionLock
        private set
    lateinit var decisions: DecisionWriter
        private set
    lateinit var sorting: MessageSorting
        private set
    lateinit var writer: MessageWriter
        private set
    lateinit var import: FirstImport
        private set
    lateinit var contacts: ContactChanges
        private set
    lateinit var arrivals: Arrivals
        private set
    lateinit var pass: LightPass
        private set
    lateinit var sync: MessageSync
        private set
    lateinit var rebuild: Rebuild
        private set
    lateinit var ownNumbers: OwnNumberChange
        private set

    /** What the phone says its numbers are. */
    var reported: Map<Int, String>? = null
    var onRenamed: () -> Unit = {}

    /** Runs each time the phone is asked for them, once in each start. */
    var onAskedForNumbers: suspend () -> Unit = {}

    val imports = FakeImports()
    lateinit var startup: DataStartup
        private set

    override fun before() {
        folder.create()
        open()
        runBlocking { seed() }
    }

    override fun after() {
        close()
        folder.delete()
    }

    /** An empty store and new databases. */
    fun reset() {
        close()
        files().forEach { it.delete() }
        store.clear()
        store.onCall = {}
        open()
        runBlocking { seed() }
    }

    fun restart() {
        close()
        open()
    }

    private fun files(): List<File> =
        folder.root
            .listFiles()
            .orEmpty()
            .filter { it.isFile }

    /** Both databases as they are now, to come back to. */
    fun keep(name: String) {
        close()
        val into = folder.root.resolve(name).apply { deleteRecursively() }
        files().forEach { it.copyTo(into.resolve(it.name)) }
        open()
    }

    fun back(name: String) {
        close()
        files().forEach { it.delete() }
        folder.root
            .resolve(name)
            .listFiles()
            .orEmpty()
            .forEach { it.copyTo(folder.root.resolve(it.name)) }
        open()
    }

    /** From now on an empty derived.db is handed out, as after a damaged one was replaced. */
    fun replaceDerived() {
        derived = openDerived(folder.root.resolve("derived-new.db").path, driver)
    }

    /** No more faults from the store or the phone state. */
    fun disarm() {
        store.onCall = {}
        phoneState.savesBeforeFailure = Int.MAX_VALUE
    }

    /** derived.db is lost; user.db and the store stay. */
    fun loseDerived() {
        close()
        files().filter { it.name.startsWith("derived.db") }.forEach { it.delete() }
        open()
    }

    private fun open() {
        driver = CrashingDriver()
        user = openUser(folder.root.resolve("user.db").path, driver)
        derived = openDerived(folder.root.resolve("derived.db").path, driver)
        lock = WriterLock()
        databases = OpenDatabases({ user }, { derived })
        catchUp = CatchUp(databases, lock, phone, phone)
        val own: suspend () -> OwnNumbers = {
            val saved = phoneState.state.first()
            saved.toOwnNumbers()
        }
        decisionLock = DecisionLock()
        decisions = DecisionWriter(databases, store, Countries(phoneState, phone), phone, own, phone, decisionLock)
        val countries = Countries(phoneState, phone)
        senders = SenderFactsReader(phone, store, phone, own)
        sorting =
            MessageSorting(
                senders,
                countries,
                own,
                phone,
                { message, senderFacts ->
                    sorted++
                    facts += senderFacts
                    runBlocking { beforeSort(message) }
                    parser(message, senderFacts)
                },
                { rule, sender, text ->
                    tries?.invoke(rule, sender, text) ?: MessageSorter().tryRule(rule, sender, text)
                },
            )
        writer =
            MessageWriter(
                databases,
                store,
                phone,
                lock,
                catchUp,
                decisions,
                sorting,
                countries,
                phone,
                own,
                phone,
                sortedRows = { refs, isRebuild ->
                    sortedRefs.addAll(refs)
                    if (isRebuild) rebuiltRefs.addAll(refs)
                },
                codeRing = CodeRing({ floorMs }, { it in others }, { ringClock }),
            )
        import = FirstImport(store, databases, writer, phone, pageSize)
        contacts = ContactChanges(phone, databases, lock, phone, own)
        arrivals = Arrivals(store, writer, databases, lock, contacts, phone)
        pass = LightPass(store, databases, writer, arrivals, lock, catchUp, phone, own, phone)
        openUpkeep(countries)
    }

    // What brings data up to date: after the parts that write it.
    private fun openUpkeep(countries: Countries) {
        rebuild = Rebuild(store, databases, writer)
        ownNumbers =
            OwnNumberChange(
                {
                    onAskedForNumbers()
                    reported
                },
                phoneState,
                store,
                databases,
                lock,
                countries,
                phone,
                onRenamed = { onRenamed() },
            )
        sync = MessageSync(pass, contacts, arrivals, store, rebuild)
        startup =
            DataStartup(
                databases,
                phone,
                lock,
                ownNumbers,
                catchUp,
                sync,
                contacts,
                imports,
                rebuild,
                IndexCleaner(databases),
            )
    }

    private fun close() {
        user.close()
        derived.close()
    }

    suspend fun seed(generation: String = "made-up-generation") =
        user.dao().putInfo(DbInfoRow(1, generation, 0, null, null))

    /** Puts [messages] in the store and writes them, as the app does for a new one. */
    suspend fun arrive(vararg messages: StoredMessage): WriteResult {
        messages.forEach(store::add)
        return writer.write(messages.toList(), Origin.NEW)
    }

    /** Writes what the store holds at [refs] now. */
    suspend fun write(
        vararg refs: MessageRef,
        origin: Origin = Origin.REBUILD,
    ): WriteResult = writer.write(stored(*refs), origin)

    suspend fun stored(vararg refs: MessageRef): List<StoredMessage> =
        (store.read(refs.toList()) as StoreAnswer.Rows).value

    fun exactOf(message: StoredMessage) = printsOf(message, OwnNumbers()).exact

    fun handle(message: StoredMessage) = MessageHandle(message.ref, exactOf(message))

    suspend fun rows(): List<MessageRow> = derived.dao().allRows(0, Int.MAX_VALUE)

    suspend fun rowOf(ref: MessageRef): MessageRow = derived.dao().rowsAt(ref.kind, listOf(ref.id)).single()

    suspend fun noteAt(ref: MessageRef): MessageDecisionRow? =
        user.dao().notesAt(ref.kind, listOf(ref.id)).singleOrNull()

    suspend fun allNotes(): List<MessageDecisionRow> = user.dao().notesById((1L..MANY_NOTES).toList())

    /** A note on [message] under [providerId], as an act or an earlier import left it. */
    suspend fun addNote(
        message: StoredMessage,
        providerId: Long? = message.ref.id,
        change: (MessageDecisionRow) -> MessageDecisionRow,
    ): Long {
        val info = checkNotNull(user.dao().info())
        val prints = printsOf(message, OwnNumbers())
        val note =
            MessageDecisionRow(
                kind = message.ref.kind,
                providerId = providerId,
                fingerprint = prints.fingerprint,
                exactPrint = prints.exact,
                recipe = 1,
                dateMs = message.dateMs,
                decidedAt = 1,
                changeSeq = info.lastChange + 1,
            )
        user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
        return user.dao().insertNote(change(note))
    }

    suspend fun noteById(id: Long): MessageDecisionRow = user.dao().notesById(listOf(id)).single()

    private companion object {
        const val MANY_NOTES = 200L
    }
}
