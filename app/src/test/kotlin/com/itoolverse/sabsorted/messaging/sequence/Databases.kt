// Both databases on files, as the app reaches them: each can be gone or held for a while.

package com.itoolverse.sabsorted.messaging.sequence

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.db.openDerived
import com.itoolverse.sabsorted.data.db.openUser
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.ContinuationInterceptor

/** No wait for the disk: nothing here loses power. */
private class Unsynced : SQLiteDriver {
    private val inner = BundledSQLiteDriver()

    override fun open(fileName: String): SQLiteConnection =
        inner.open(fileName).also { it.execSQL("PRAGMA synchronous=OFF") }
}

internal class GatedDatabases(
    private val phone: Phone,
) : DatabaseAccess,
    AutoCloseable {
    private val driver = CrashingDriver(GuardedDriver(Unsynced())).also { it.onStep = { _, _ -> phone.point() } }
    private val userOpened = lazy { openUser(phone.folder.resolve("user.db").path, driver) }
    private val derivedOpened = lazy { openDerived(phone.folder.resolve("derived.db").path, driver) }

    /** For the laws, which read whatever the app can. */
    val userNow: UserDatabase get() = userOpened.value
    val derivedNow: DerivedDatabase get() = derivedOpened.value

    override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? =
        pass(phone.derived) { work(derivedNow) }

    override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = pass(phone.user) { work(userNow) }

    // The work is run to its end on this thread, so that a run does the same each time. A held database is waited
    // for before, never with a connection in hand.
    private suspend fun <T> pass(
        gate: Gate,
        work: suspend () -> T,
    ): T? {
        gate.held?.await()
        phone.point()
        if (gate.isUnreadable) return null
        val kept = currentCoroutineContext().minusKey(ContinuationInterceptor).minusKey(Job)
        return runBlocking(kept) { work() }
    }

    // Those who watch only wait for an answer.
    @Suppress("UNCHECKED_CAST")
    private fun <T> answering(gate: Gate): Flow<T?> = flowOf(if (gate.isUnreadable) null else Unit as T)

    override fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>): Flow<T?> = answering(phone.derived)

    override fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?> = answering(phone.user)

    override fun close() {
        if (userOpened.isInitialized()) userNow.close()
        if (derivedOpened.isInitialized()) derivedNow.close()
    }
}
