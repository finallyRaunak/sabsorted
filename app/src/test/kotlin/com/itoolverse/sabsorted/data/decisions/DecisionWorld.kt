package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.db.openDerived
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.MessageRow
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.NO_HOOK
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.store.SimCards
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.SpamFinding
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder

/** A store, both databases on files of their own, and the parts under test. [restart] is a new process. */
class DecisionWorld : ExternalResource() {
    private val folder = TemporaryFolder()

    val store = FakeMessageStore()
    val phone = FakePhone()
    var wordRulesAdded = 0

    var ownNumbers = OwnNumbers()

    /** Makes every catch-up throw, and no act. */
    var catchUpFails = false

    lateinit var repo: StoredDecisionRepository
        private set
    lateinit var writer: DecisionWriter
        private set
    lateinit var lock: WriterLock
        private set

    lateinit var driver: CrashingDriver
        private set
    lateinit var user: UserDatabase
        private set
    lateinit var derived: DerivedDatabase
        private set
    lateinit var catchUp: CatchUp
        private set

    override fun before() {
        folder.create()
        open()
    }

    override fun after() {
        close()
        folder.delete()
    }

    fun restart() {
        close()
        open()
    }

    /** Empty databases and an empty store, for one more run of a test. */
    suspend fun startOver() {
        close()
        listOf("user.db", "derived.db").forEach { name ->
            folder.root
                .listFiles()
                .orEmpty()
                .filter { it.name.startsWith(name) }
                .forEach { it.delete() }
        }
        store.clear()
        wordRulesAdded = 0
        catchUpFails = false
        open()
        seed()
    }

    private fun open() {
        driver = CrashingDriver()
        user = openUser(folder.root.resolve("user.db").path, driver)
        derived = openDerived(folder.root.resolve("derived.db").path, driver)
        val sims =
            object : SimCards by phone {
                override suspend fun anyAbroad(): Boolean? {
                    check(!catchUpFails) { "made-up failure" }
                    return phone.anyAbroad()
                }
            }
        lock = WriterLock()
        val databases = OpenDatabases({ user }, { derived })
        catchUp = CatchUp(databases, lock, sims, phone)
        writer =
            DecisionWriter(
                databases,
                store,
                Countries(FakePhoneState(), sims),
                phone,
                { ownNumbers },
                phone,
                DecisionLock(),
            )
        repo = StoredDecisionRepository(databases, writer, catchUp, NO_HOOK) { wordRulesAdded++ }
    }

    private fun close() {
        user.close()
        derived.close()
    }

    suspend fun seed(
        generation: String = "made-up-generation",
        lastChange: Long = 0,
    ) = user.dao().putInfo(DbInfoRow(1, generation, lastChange, null, null))

    /** Takes the next change number, as every transaction on user.db does. */
    suspend fun nextChange(): Long {
        val info = checkNotNull(user.dao().info())
        user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
        return info.lastChange + 1
    }

    /** A message in the store, and its row as sorting would have written it. */
    @Suppress("LongParameterList") // One for each thing a test varies.
    suspend fun receive(
        message: StoredMessage,
        codeProtected: Boolean = false,
        wordRuleIds: String = "",
        ruleCategory: Category? = Category.GENERAL,
        scamFinding: SpamFinding? = null,
    ): MessageRef {
        store.add(message)
        derived.dao().insertRow(rowFor(message, codeProtected, wordRuleIds, ruleCategory, scamFinding))
        return message.ref
    }

    @Suppress("LongParameterList") // One for each thing a test varies.
    fun rowFor(
        message: StoredMessage,
        codeProtected: Boolean = false,
        wordRuleIds: String = "",
        ruleCategory: Category? = Category.GENERAL,
        scamFinding: SpamFinding? = null,
    ): MessageRow {
        val keys = KeyMaker(phone, OwnNumbers())
        val prints = printsOf(message, OwnNumbers())
        val key = if (message.box.isIncoming) keys.senderKey(message.sender, null) else null
        return MessageRow(
            rowId = 0,
            kind = message.ref.kind,
            providerId = message.ref.id,
            fingerprint = prints.fingerprint,
            exactPrint = prints.exact,
            recipe = 1,
            chatKey = keys.chatKey(message, null),
            partyMark = partyMarkOf(message.parties),
            senderKey = key?.value,
            keyAssumed = key?.assumed == true,
            dateMs = message.dateMs,
            listDateMs = message.dateMs,
            box = message.box,
            isRead = message.isRead,
            simSubId = message.subId,
            threadId = null,
            senderKind = null,
            messageType = null,
            senderCheck = null,
            brandId = null,
            ruleCategory = ruleCategory,
            ruleReason = null,
            ruleWarnings = "",
            scamFinding = scamFinding,
            codeProtected = codeProtected,
            codeAlerted = false,
            wordRuleIds = wordRuleIds,
            rulesSeq = 0,
            heldSeq = 0,
            ruleVersion = 1,
            sortedAt = null,
            tags = "",
            category = ruleCategory,
            reason = null,
            placement = MessagePlace.INBOX,
            warnings = "",
        )
    }

    /** A message that arrives now, placed as the writer of pages places it. */
    suspend fun arrive(message: StoredMessage): MessageRef {
        val ref = receive(message)
        val row = rowOf(ref)
        // Not known: the stored answer, else false, as catch-up takes it.
        val abroad = phone.anyAbroad() ?: (derived.dao().state(SyncKey.ANY_ABROAD)?.endsWith("true") == true)
        val placed = placeRewritten(row, 0, noteAt(ref), user.snapshot(abroad))
        derived.dao().updatePlacement(
            row.rowId,
            placed.effect.category,
            placed.effect.reason,
            placed.effect.placement,
            warningsText(placed.effect.warnings),
        )
        derived.dao().updateHeld(row.rowId, placed.heldSeq)
        return ref
    }

    suspend fun handle(ref: MessageRef): MessageHandle {
        val message = (store.read(listOf(ref)) as StoreAnswer.Rows).value.single()
        return MessageHandle(ref, printsOf(message, OwnNumbers()).exact)
    }

    suspend fun rows(): List<MessageRow> = derived.dao().allRows(0, Int.MAX_VALUE)

    suspend fun rowOf(ref: MessageRef): MessageRow = derived.dao().rowsAt(ref.kind, listOf(ref.id)).single()

    suspend fun placeOf(ref: MessageRef): MessagePlace = rowOf(ref).placement

    suspend fun noteAt(ref: MessageRef): MessageDecisionRow? =
        user.dao().notesAt(ref.kind, listOf(ref.id)).singleOrNull()
}
