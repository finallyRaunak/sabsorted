// Both databases on files, as the app reaches them: each can be gone or held for a while.

package com.itoolverse.sabsorted.messaging.sequence

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.db.DatabaseKeeper
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.fake.CrashingDriver
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

/** No wait for the disk: nothing here loses power. */
private class Unsynced : SQLiteDriver {
    private val inner = BundledSQLiteDriver()

    override fun open(fileName: String): SQLiteConnection =
        inner.open(fileName).also { it.execSQL("PRAGMA synchronous=OFF") }
}

private class Box<T>(
    val value: T,
)

private object Inside : CoroutineContext.Element, CoroutineContext.Key<Inside> {
    override val key: CoroutineContext.Key<*> get() = this
}

/** The databases as DataModule keeps them, each behind its gate. */
internal class GatedDatabases(
    private val phone: Phone,
) : DatabaseAccess,
    AutoCloseable {
    private val driver = CrashingDriver(GuardedDriver(Unsynced())).also { it.onStep = { _, _ -> phone.point() } }
    private val keeper =
        DatabaseKeeper(
            folder = phone.folder.resolve("databases"),
            damagedFolder = phone.folder.resolve("damaged"),
            phoneState = phone.phoneState,
            clock = { phone.now },
            newGenerationId = { "made-up-${++phone.generations}" },
            driver = driver,
            files = phone.files,
        )

    /** For the laws, which read whatever the app can, at no place where the process could end. */
    fun <T> userNow(work: suspend (UserDatabase) -> T): T =
        phone.unmarked { runBlocking { checkNotNull(keeper.user { Box(work(it)) }).value } }

    fun <T> derivedNow(work: suspend (DerivedDatabase) -> T): T =
        phone.unmarked { runBlocking { checkNotNull(keeper.derived { Box(work(it)) }).value } }

    override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? =
        pass(phone.derived) { keeper.derived(work) }

    override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = pass(phone.user) { keeper.user(work) }

    // The work is run to its end on this thread, so that a run does the same each time. A held database is waited
    // for before. Inside work on the other one there is no waiting in that way, as only a later step lets it go:
    // there it is not to be had.
    private suspend fun <T> pass(
        gate: Gate,
        work: suspend () -> T?,
    ): T? {
        val held = gate.held
        val isInside = held != null && currentCoroutineContext()[Inside] != null
        if (!isInside) {
            held?.await()
            // A process that has ended does nothing more, also when what it waited for is let go.
            if (isEnded) awaitCancellation()
            phone.point()
        }
        return if (isInside || gate.isUnreadable) {
            null
        } else {
            val kept = currentCoroutineContext().minusKey(ContinuationInterceptor).minusKey(Job)
            runBlocking(kept + Inside) { work() }
        }
    }

    // Those who watch take one answer and go: it is read here and now.
    private fun <T> answering(
        gate: Gate,
        watched: () -> Flow<T?>,
    ): Flow<T?> =
        flow {
            gate.held?.await()
            emit(if (gate.isUnreadable) null else runBlocking { watched().first() })
        }

    override fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>): Flow<T?> =
        answering(phone.derived) { keeper.observeDerived(query) }

    override fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?> =
        answering(phone.user) { keeper.observeUser(query) }

    private var isEnded = false

    override fun close() {
        isEnded = true
        keeper.close()
    }
}
