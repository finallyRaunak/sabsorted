package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.decisions.DecisionWorld
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionChange
import com.itoolverse.sabsorted.data.repository.DecisionHook
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.repository.SpamRule
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.repository.Undo
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CHAT = "made-up-group"
private const val SENDER = "PHONE_NUMBER:+910000000001"
private const val OTHER = "PHONE_NUMBER:+910000000002"

/** The person's decisions reach the alert's file at once, and it is never quieter than what is saved. */
class DecisionHookTest {
    private val owing = CoroutineScope(SupervisorJob())

    @get:Rule
    val world = DecisionWorld()

    private val databases by lazy { OpenDatabases({ world.user }, { world.derived }) }

    /** Run at each state the file takes. */
    private var onFile: suspend () -> Unit = {}

    private val file = FakeAlertStateFile()

    private val watched =
        object : AlertStateFile by file {
            override fun update(change: (AlertState?) -> AlertState?) =
                file.update(change).also { runBlocking { onFile() } }

            override fun delete() = file.delete().also { runBlocking { onFile() } }
        }

    private val settings =
        object : SettingsRepository {
            override val settings = flowOf(AppSettings())

            override suspend fun update(change: (AppSettings) -> AppSettings) = false
        }

    private val keeper by lazy { SnapshotKeeper(watched, databases, settings, FakePhoneState(), owing) { emptyMap() } }

    /** Runs inside the write, before and after the decision is saved. */
    private var beforeWrite: suspend () -> Unit = {}
    private var afterWrite: suspend () -> Unit = {}

    private val hook by lazy {
        val real = SnapshotDecisionHook { keeper }
        DecisionHook { change, write ->
            real.around(change) {
                beforeWrite()
                write().also { afterWrite() }
            }
        }
    }

    private val repo by lazy { repository(hook) }

    private fun repository(hook: DecisionHook) =
        StoredDecisionRepository(databases, world.writer, world.catchUp, hook) {}

    private val silenced: List<(AlertState) -> Set<String>> =
        listOf({ it.blocked }, { it.muted }, { it.spam }, { it.mutedGroups })

    /** What the decisions say now, as a fresh file would have it. */
    private suspend fun saved(): AlertState {
        val fresh = FakeAlertStateFile()
        SnapshotKeeper(fresh, databases, settings, FakePhoneState(), owing) { emptyMap() }.refresh()
        return checkNotNull(fresh.state)
    }

    private suspend fun assertNotQuieterThanSaved(at: String) {
        val inFile = file.state ?: return
        val saved = saved()
        for (of in silenced) assertTrue("$at: the file silences more", of(saved).containsAll(of(inFile)))
    }

    private lateinit var spam: MessageHandle
    private lateinit var block: Undo

    private suspend fun silenceAll() {
        world.seed()
        val ref = world.arrive(storedSms(id = 1, address = phoneSender(1)))
        spam = world.handle(ref)
        repo.markSpam(world.rowOf(ref).chatKey)
        block = checkNotNull(repo.setOnList(SENDER, SenderList.BLOCKED, true).undo)
        repo.setOnList(OTHER, SenderList.MUTED, true)
        repo.setGroupMuted(CHAT, true)
        keeper.refresh()
    }

    private val louder: List<Pair<String, suspend () -> Unit>> =
        listOf(
            "unblock" to { repo.setOnList(SENDER, SenderList.BLOCKED, false).let {} },
            "unmute" to { repo.setOnList(OTHER, SenderList.MUTED, false).let {} },
            "trust" to { repo.setOnList(SENDER, SenderList.TRUSTED, true).let {} },
            "group" to { repo.setGroupMuted(CHAT, false).let {} },
            "undo" to { repo.undo(block).let {} },
            "not spam" to { repo.notSpam(listOf(spam)).let {} },
            "rule removed" to {
                val rules = world.user.dao()
                val rule = rules.spamRules().single()
                repo.removeSpamRule(SpamRule(rule.id, rule.value, emptyList(), rule.createdAt)).let {}
            },
        )

    @Test
    fun aDecisionIsInTheFileOnceItIsMade() =
        runBlocking {
            world.seed()
            repo.setOnList(SENDER, SenderList.BLOCKED, true)
            assertEquals(setOf(SENDER), file.state?.blocked)

            val trusted = repo.setOnList(SENDER, SenderList.TRUSTED, true)
            assertEquals(emptySet<String>(), file.state?.blocked)
            assertEquals(setOf(SENDER), file.state?.trusted)

            repo.undo(checkNotNull(trusted.undo))
            assertEquals(setOf(SENDER), file.state?.blocked)
            assertEquals(emptySet<String>(), file.state?.trusted)
        }

    @Test
    fun aLouderChangeIsAtNoStepQuieterInTheFileThanWhatIsSaved() =
        runBlocking {
            for ((name, act) in louder) {
                world.startOver()
                silenceAll()
                var looked = 0
                onFile = { assertNotQuieterThanSaved("$name, file ${++looked}") }
                beforeWrite = { assertNotQuieterThanSaved("$name, before the save") }
                afterWrite = { assertNotQuieterThanSaved("$name, after the save") }

                act()

                assertTrue("$name was watched", looked >= 2)
                onFile = {}
                beforeWrite = {}
                afterWrite = {}
                assertEquals("$name ends as saved", saved(), file.state)
            }
        }

    @Test
    fun aProcessThatEndsOnceTheChangeIsSavedLeavesNoQuieterFile() =
        runBlocking {
            for ((name, act) in louder) {
                world.startOver()
                silenceAll()
                var atTheEnd: AlertState? = null
                // What the file holds at that moment is all a next process has.
                afterWrite = { atTheEnd = file.state }

                act()

                file.state = atTheEnd
                assertNotQuieterThanSaved(name)
                afterWrite = {}
            }
        }

    @Test
    fun aChangeThatIsNotSavedLeavesTheFileAsItWas() =
        runBlocking {
            silenceAll()
            val rule = SpamRule(999, SENDER, emptyList(), 0)
            val before = file.state

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, repo.removeSpamRule(rule).outcome)
            assertEquals(before, file.state)

            beforeWrite = { error("made up: the database takes no write") }
            for ((name, act) in louder) {
                act()
                assertEquals(name, before, file.state)
            }
        }

    @Test
    fun aDecisionThatCannotBeKeptFromTheFileIsNotSaved() =
        runBlocking {
            silenceAll()
            val muted = repo.setOnList(SENDER, SenderList.MUTED, true)
            file.writes = false
            file.deletes = false

            val decided = repo.setOnList(SENDER, SenderList.BLOCKED, false)

            assertEquals(DecisionOutcome.UNAVAILABLE, decided.outcome)
            assertNull(decided.undo)
            assertEquals(DecisionOutcome.UNAVAILABLE, repo.undo(checkNotNull(muted.undo)))
            assertEquals(setOf(SENDER), saved().blocked)
            assertEquals(setOf(SENDER, OTHER), saved().muted)
        }

    @Test
    fun twoChangesAtOnceAreSavedOneAfterTheOther() =
        runBlocking {
            silenceAll()
            val gate = CompletableDeferred<Unit>()
            var writes = 0
            afterWrite = { if (++writes == 1) gate.await() }
            onFile = { assertNotQuieterThanSaved("two at once") }

            val first = async { repo.setOnList(SENDER, SenderList.BLOCKED, false) }
            val second = async { repo.setOnList(OTHER, SenderList.BLOCKED, true) }
            withTimeout(5_000) { while (writes == 0) delay(1) }
            // Long enough for the second to save, were it not waiting.
            delay(100)
            assertEquals("the second waits", 1, writes)
            gate.complete(Unit)
            first.await()
            second.await()

            assertEquals(saved(), file.state)
            assertEquals(setOf(OTHER), file.state?.blocked)
        }

    // What each decision tells, and that the lists are brought up only once the hook has let go.
    @Test
    fun eachDecisionThatTheFileHoldsTellsWhatItIs() =
        runBlocking {
            world.seed()
            val ref = world.arrive(storedSms(id = 1, address = phoneSender(1)))
            val told = mutableListOf<String>()
            val telling =
                repository { change: DecisionChange, write: suspend () -> Boolean ->
                    val before = world.placeOf(ref)
                    write().also {
                        told += describe(change)
                        assertEquals("not inside the catch-up", before, world.placeOf(ref))
                    }
                }
            val handle = world.handle(ref)
            val key = checkNotNull(world.rowOf(ref).senderKey)
            val chat = world.rowOf(ref).chatKey

            telling.setStarred(handle, true)
            telling.moveTo(handle, Category.MONEY, false)
            telling.setArchived(chat, true)
            telling.setArchived(chat, false)
            telling.moveToBin(listOf(handle))
            telling.takeOutOfBin(listOf(handle))
            telling.setPinned(chat, true)
            telling.addWordRule(listOf("made-up"))
            assertEquals(emptyList<String>(), told)

            val blocked = telling.setOnList(key, SenderList.BLOCKED, true)
            assertEquals(MessagePlace.BLOCKED, world.placeOf(ref))
            telling.undo(checkNotNull(blocked.undo))
            telling.setGroupMuted(CHAT, true)
            telling.markSpam(chat)
            telling.notSpam(listOf(handle))
            val rules = world.user.dao().spamRules()
            val sender = rules.first { it.ruleType == SpamRuleType.SENDER }
            telling.removeSpamRule(SpamRule(sender.id, sender.value, emptyList(), sender.createdAt))
            val words = rules.first { it.ruleType == SpamRuleType.WORDS }
            telling.removeSpamRule(SpamRule(words.id, null, listOf("made-up"), words.createdAt))

            assertEquals(
                listOf(
                    "list $key BLOCKED true",
                    "undone",
                    "group $CHAT true",
                    "spam",
                    "not spam",
                    "rule of ${sender.value}",
                    "rule of null",
                ),
                told,
            )
        }

    private fun describe(change: DecisionChange) =
        when (change) {
            is DecisionChange.OnList -> "list ${change.senderKey} ${change.list} ${change.listed}"
            is DecisionChange.GroupMuted -> "group ${change.chatKey} ${change.muted}"
            DecisionChange.MarkedSpam -> "spam"
            DecisionChange.NotSpam -> "not spam"
            is DecisionChange.SpamRuleRemoved -> "rule of ${change.senderKey}"
            DecisionChange.Undone -> "undone"
        }

    @Test
    fun aSavedDecisionStaysSavedWhateverTheHookThrowsAfterIt() =
        runBlocking {
            world.seed()
            val ref = world.arrive(storedSms(id = 1, address = phoneSender(1)))
            val failing =
                repository { _: DecisionChange, write: suspend () -> Boolean ->
                    write()
                    error("made up")
                }

            val decided = failing.setOnList(checkNotNull(world.rowOf(ref).senderKey), SenderList.BLOCKED, true)

            assertEquals(DecisionOutcome.DONE, decided.outcome)
            assertNotNull(decided.undo)
            assertEquals("caught up", MessagePlace.BLOCKED, world.placeOf(ref))
        }

    @Test
    fun anErrorOfTheWriteIsNotSwallowed() {
        runBlocking { silenceAll() }
        afterWrite = { throw OutOfMemoryError("made up") }

        assertThrows(OutOfMemoryError::class.java) {
            runBlocking { repo.setOnList(SENDER, SenderList.BLOCKED, false) }
        }
        assertEquals(emptySet<String>(), file.state?.blocked)
    }

    @Test
    fun aChangeNamesNobodyWhenPrinted() {
        val changes =
            listOf(
                DecisionChange.OnList(SENDER, SenderList.BLOCKED, true),
                DecisionChange.GroupMuted(SENDER, true),
                DecisionChange.SpamRuleRemoved(SENDER),
            )

        changes.forEach { assertTrue("$it", "0000" !in it.toString()) }
    }
}
