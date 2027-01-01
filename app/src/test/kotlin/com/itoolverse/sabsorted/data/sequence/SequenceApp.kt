// The app is put together in one place, as its modules do it.
@file:Suppress("LongMethod")

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.FakeImports
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.NO_HOOK
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.ImportProgress
import com.itoolverse.sabsorted.data.repository.ListReading
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.repository.StoredMessageRepository
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.sync.Arrivals
import com.itoolverse.sabsorted.data.sync.CodeRing
import com.itoolverse.sabsorted.data.sync.ContactChanges
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.MessageSorting
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.OwnNumberChange
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.SenderFactsReader
import com.itoolverse.sabsorted.data.sync.toOwnNumbers
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.random.Random

/** The app over one phone, and the model beside it. The model is in the files beside this one. */
internal class SequenceApp(
    val root: File,
    val isWatched: Boolean,
    val limits: Random,
) {
    val store = FakeMessageStore()
    val phone = FakePhone()
    val settings = FakePhoneState()
    var isUserThere = true
    var generations = 0
    var reported: Map<Int, String>? = null

    lateinit var driver: CrashingDriver
    lateinit var keeper: DatabaseKeeper
    lateinit var access: DatabaseAccess
    lateinit var repo: StoredDecisionRepository
    lateinit var import: FirstImport
    lateinit var sync: MessageSync
    lateinit var startup: DataStartup
    lateinit var lists: StoredMessageRepository
    lateinit var search: StoredSearchRepository
    var watching: Job? = null

    val uids = mutableListOf<Uid>()

    /** What was at each id and date since the index was last made whole: another text there is not looked at. */
    val contentAt = mutableMapOf<Pair<MessageRef, Long>, MutableSet<String>>()
    val live = LinkedHashMap<MessageRef, Live>()
    val blocked = mutableSetOf<String>()
    val trusted = mutableSetOf<String>()
    val spamRules = mutableMapOf<String, Long>()
    val wordRules = mutableSetOf<String>()
    val lastSet = mutableMapOf<String, Int>()
    val undos = ArrayDeque<Taken>()
    val handles = mutableListOf<Pair<MessageHandle, Uid>>()
    val names = mutableMapOf<Int, String>()
    val oldNames = mutableSetOf<String>()

    /** Names the index has to know, as of the last clean opening. */
    var indexedNames = emptyMap<Int, String>()
    var isWithdrawnDone = false
    var acts = 0
    var contents = 0
    var nameNumber = 0
    var isImported = false

    /** The rows as they stood after the last step, for the alerted marks. */
    val seenRows = mutableMapOf<MessageRef, SeenRow>()
    var isImportOpen = true
    var alertedRef: MessageRef? = null

    /** Messages listed before it do not ring; null until one is set. */
    var floorMs: Long? = null
    var isIndexClean = false

    /** The most copies of one content that were there at once since one of them was binned. */
    val mostCopies = mutableMapOf<String, Int>()

    /** The sending time alone was changed: such a message keeps its old place, documented. */
    var isSentChanged = false

    // --- the app ---

    fun open() {
        driver = CrashingDriver()
        keeper =
            DatabaseKeeper(
                folder = root.resolve("databases"),
                damagedFolder = root.resolve("damaged"),
                phoneState = settings,
                clock = phone::nowMs,
                newGenerationId = { "made-up-${++generations}" },
                driver = driver,
                files = NoFlush(),
            )
        val kept = keeper
        access =
            object : DatabaseAccess {
                override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? = kept.derived(work)

                override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? =
                    if (isUserThere) kept.user(work) else null

                override fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>) = kept.observeDerived(query)

                override fun <T> observeUser(query: (UserDatabase) -> Flow<T>) = kept.observeUser(query)
            }
        val own: suspend () -> OwnNumbers = { settings.state.first().toOwnNumbers() }
        val lock = WriterLock()
        val catchUp = CatchUp(access, lock, phone, phone)
        val countries = Countries(settings, phone)
        val decisions = DecisionWriter(access, store, countries, phone, own, phone, DecisionLock())
        repo = StoredDecisionRepository(access, decisions, catchUp, NO_HOOK) {}
        val sorting = MessageSorting(SenderFactsReader(phone, store, phone, own), countries, own, phone)
        val ring = CodeRing({ floorMs }, { live[it]?.uid?.isOthers == true }, phone::nowMs)
        val writer =
            MessageWriter(
                access,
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
                codeRing = ring,
            )
        import = FirstImport(store, access, writer, phone, pageSize = 7)
        val contacts = ContactChanges(phone, access, lock, phone, own)
        val rebuild = Rebuild(store, access, writer)
        val arrivals = Arrivals(store, writer, access, lock, contacts, phone)
        val pass = LightPass(store, access, writer, arrivals, lock, catchUp, phone, own, phone)
        sync = MessageSync(pass, contacts, arrivals, store, rebuild)
        val renaming = OwnNumberChange({ reported }, settings, store, access, lock, countries, phone)
        startup =
            DataStartup(
                access,
                phone,
                lock,
                renaming,
                catchUp,
                sync,
                contacts,
                FakeImports(),
                rebuild,
                IndexCleaner(access),
            )
        lists =
            StoredMessageRepository(
                access,
                store,
                phone,
                phone,
                countries,
                own,
                importProgress = flowOf(ImportProgress.NotStarted),
                reading = ListReading(limits.nextInt(1, 9), limits.nextInt(1, 4), limits.nextInt(1, 9)),
                nowMs = phone::nowMs,
            )
        search = StoredSearchRepository(access, store, phone, own)
        if (isWatched) {
            watching = CoroutineScope(Dispatchers.Default).launch { runCatching { lists.changes().collect { } } }
        }
    }

    fun close() {
        watching?.cancel()
        runBlocking { watching?.join() }
        keeper.close()
    }

    fun restart() {
        close()
        open()
        // The undo bar goes with the process.
        undos.clear()
        isUserThere = true
    }

    // --- the model ---
}
