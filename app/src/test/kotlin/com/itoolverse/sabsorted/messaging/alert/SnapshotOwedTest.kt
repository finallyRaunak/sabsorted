package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.Executors

private const val SENDER = "PHONE_NUMBER:+910000000001"
private const val LONG = 60_000L
private const val SHORT = 20L
private const val LIMIT = 10_000L
private const val IO = "made-up-io"

/** A file that could not be brought up to the decisions is owed that, and the keeper's file work is its own. */
class SnapshotOwedTest {
    @get:Rule
    val databases = TestDatabases()

    /** Null while user.db gives no answer. */
    private val answers = MutableStateFlow<List<String>?>(null)
    private var reads = 0

    private val access by lazy {
        object : OpenDatabases({ databases.user }, { databases.derived }) {
            override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? {
                reads++
                return super.user(work)
            }

            @Suppress("UNCHECKED_CAST")
            override fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?> = answers.map { it as T? }
        }
    }

    private val file = FakeAlertStateFile()
    private val fileThreads = mutableSetOf<String>()
    private var onFile: () -> Unit = {}

    private val watched =
        object : AlertStateFile by file {
            override fun update(change: (AlertState?) -> AlertState?): Boolean {
                fileThreads += Thread.currentThread().name
                return file.update(change).also { onFile() }
            }

            override fun delete(): Boolean {
                fileThreads += Thread.currentThread().name
                return file.delete()
            }
        }

    private val settings =
        object : SettingsRepository {
            override val settings = flowOf(AppSettings())

            override suspend fun update(change: (AppSettings) -> AppSettings) = false
        }

    private val scope = CoroutineScope(SupervisorJob())
    private val io = Executors.newSingleThreadExecutor { Thread(it, IO) }.asCoroutineDispatcher()

    private fun keeper(vararg waits: Long) =
        SnapshotKeeper(watched, access, settings, FakePhoneState(), scope, io, waits.toList()) { emptyMap() }

    @Before
    fun block() =
        runBlocking {
            val dao = databases.user.dao()
            dao.putInfo(DbInfoRow(generationId = "made-up", lastChange = 0, importedAt = null, derivedLostAt = null))
            dao.upsertSenderRule(SenderRuleRow(SENDER, SenderList.BLOCKED, 1, null, 1))
        }

    @After
    fun end() {
        scope.coroutineContext.job.cancel()
        io.close()
    }

    private fun owed(): List<Job> {
        val running = scope.coroutineContext.job.children
        return running.toList()
    }

    /** An undo that user.db does not take, with no answer from it for the file either. */
    private suspend fun undoWithoutDatabase(keeper: SnapshotKeeper) {
        keeper.refresh()
        access.userThere = false
        keeper.around(AlertChange.undo()) { false }
        assertEquals("lifted", emptySet<String>(), file.state?.blocked)
    }

    private suspend fun awaitBlockBack() = withTimeout(LIMIT) { while (file.state?.blocked != setOf(SENDER)) delay(1) }

    @Test(timeout = LIMIT * 2)
    fun aFileLeftLiftedIsBroughtUpWhenTheDatabaseAnswersNext() =
        runBlocking {
            val keeper = keeper(LONG)
            undoWithoutDatabase(keeper)

            access.userThere = true
            answers.value = emptyList()

            awaitBlockBack()
        }

    @Test(timeout = LIMIT * 2)
    fun withNoWordFromTheDatabaseItIsTriedAgainAfterAWhile() =
        runBlocking {
            val keeper = keeper(SHORT, SHORT, LONG)
            undoWithoutDatabase(keeper)

            access.userThere = true

            awaitBlockBack()
        }

    @Test(timeout = LIMIT)
    fun aFileThatCannotBeWrittenIsNotTriedAgainAtOnceWhileTheDatabaseAnswers() =
        runBlocking {
            val keeper = keeper(LONG, LONG)
            keeper.refresh()
            answers.value = emptyList()
            file.writes = false
            val before = reads

            keeper.around(AlertChange.quieter()) { true }
            delay(SHORT * 10)

            assertEquals("the change, and one try", 2, reads - before)
        }

    @Test(timeout = LIMIT)
    fun theTriesComeToAnEnd() =
        runBlocking {
            val keeper = keeper(SHORT, SHORT, SHORT)
            undoWithoutDatabase(keeper)
            val before = reads

            owed().joinAll()

            assertEquals(3, reads - before)
            assertEquals(emptyList<Job>(), owed())
        }

    @Test(timeout = LIMIT)
    fun aSecondFailureLeavesOneSetOfTries() =
        runBlocking {
            val keeper = keeper(LONG)
            undoWithoutDatabase(keeper)

            keeper.around(AlertChange.undo()) { false }
            delay(SHORT)

            assertEquals(1, owed().size)
        }

    @Test
    fun aFileThatCouldBeBroughtUpIsOwedNothing() =
        runBlocking {
            val keeper = keeper(LONG)
            keeper.refresh()

            keeper.around(AlertChange.undo()) { false }

            assertEquals(emptyList<Job>(), owed())
        }

    @Test
    fun theFileIsWrittenAndRemovedOffTheCallersThread() =
        runBlocking {
            val keeper = keeper()
            keeper.refresh()
            keeper.around(AlertChange.undo()) { false }
            file.writes = false
            keeper.around(AlertChange.undo()) { false }

            assertEquals(setOf(IO), fileThreads.map { it.substringBefore(" @") }.toSet())
        }

    @Test(timeout = LIMIT)
    fun aChangeCancelledOnceTheFileIsLouderPutsItBack() =
        runBlocking {
            val keeper = keeper()
            keeper.refresh()
            val change =
                async(start = CoroutineStart.LAZY) {
                    keeper.around(AlertChange.undo()) { true }
                }
            onFile = {
                onFile = {}
                change.cancel()
            }

            change.join()

            assertTrue(change.isCancelled)
            assertEquals(setOf(SENDER), file.state?.blocked)
        }
}
