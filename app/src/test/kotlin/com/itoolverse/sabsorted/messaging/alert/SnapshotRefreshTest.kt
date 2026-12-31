package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.settings.SettingsRepository
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.messaging.fake.FakeAlertStateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val SENDER = "PHONE_NUMBER:+910000000001"

// A refresh that waited for what it is called from would never end.
private const val LIMIT = 10_000L

/** The file is brought up to what was replaced or renamed, by whoever finds it, without ever waiting for it. */
class SnapshotRefreshTest {
    private val owing = CoroutineScope(SupervisorJob())

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = FakeAlertStateFile()
    private var replaced = 0

    private val refresh = SnapshotRefresh(scope) { keeper }

    private val databases by lazy {
        val told = {
            replaced++
            refresh()
        }
        val root = folder.root
        DatabaseKeeper(root.resolve("databases"), root.resolve("damaged"), FakePhoneState(), onReplaced = told)
    }

    private val settings =
        object : SettingsRepository {
            override val settings = flowOf(AppSettings())

            override suspend fun update(change: (AppSettings) -> AppSettings) = false
        }

    private val keeper: SnapshotKeeper by lazy {
        SnapshotKeeper(file, databases, settings, FakePhoneState(), owing) { emptyMap() }
    }

    @After
    fun close() {
        settle()
        databases.close()
    }

    private fun settle() =
        runBlocking {
            val running = scope.coroutineContext.job.children
            running.toList().joinAll()
        }

    private fun block() =
        runBlocking {
            databases.user { it.dao().upsertSenderRule(SenderRuleRow(SENDER, SenderList.BLOCKED, 1, null, 1)) }
            keeper.refresh()
        }

    private fun damage() {
        databases.close()
        folder.root.resolve("databases/user.db").writeBytes(ByteArray(4096) { 7 })
    }

    @Test(timeout = LIMIT)
    fun aFirstUserDatabaseReplacesNothing() {
        block()

        assertEquals(0, replaced)
        assertEquals(setOf(SENDER), file.state?.blocked)
    }

    @Test(timeout = LIMIT)
    fun aReplacedUserDatabaseBringsTheFileUpToIt() {
        block()
        damage()

        runBlocking { databases.user { it.dao().info() } }
        settle()

        assertEquals(1, replaced)
        assertEquals(emptySet<String>(), file.state?.blocked)
    }

    // The replacement is found inside the keeper's own reading, with its lock and the database's held.
    @Test(timeout = LIMIT)
    fun aReplacementFoundByTheKeeperItselfHangsNothing() {
        block()
        damage()

        runBlocking { keeper.refresh() }
        settle()

        assertEquals(1, replaced)
        assertEquals(emptySet<String>(), file.state?.blocked)
    }

    @Test(timeout = LIMIT)
    fun aRefreshAskedForInsideAChangeAndADatabaseReturnsAtOnce() {
        block()

        runBlocking {
            keeper.around(AlertChange.quieter()) {
                databases.user {
                    refresh()
                    true
                } == true
            }
        }
        settle()

        assertEquals(setOf(SENDER), file.state?.blocked)
    }
}
