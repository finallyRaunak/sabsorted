// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.fake.note
import com.itoolverse.sabsorted.data.settings.PhoneState
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/** Ends the pretended process: this step and every later one fail, so nothing more reaches the disk. */
class Death : android.database.SQLException("Error code: 13, message: the process ends here")

/** Counts steps and ends the process at step [dieAt]; after that no step is done. */
class Steps(
    var dieAt: Int = Int.MAX_VALUE,
) {
    var taken = 0
        private set
    val dead get() = taken >= dieAt

    @Synchronized
    fun step() {
        taken++
        if (dead) throw Death()
    }
}

/**
 * With [flush] unset a flush opens the path and does not wait for the disk. It is still a step: what a dead process
 * wrote stays with the system either way, so no death test needs the wait.
 */
open class TestFiles(
    private val flush: Boolean,
) : SafeFiles() {
    override fun sync(path: File) =
        if (flush) super.sync(path) else FileChannel.open(path.toPath(), StandardOpenOption.READ).close()
}

class MortalFiles(
    private val steps: Steps,
    flush: Boolean = true,
) : TestFiles(flush) {
    override fun newFolder(damaged: File): File = steps.step().let { super.newFolder(damaged) }

    override fun write(
        file: File,
        text: String,
    ) = steps.step().let { super.write(file, text) }

    override fun rename(
        from: File,
        to: File,
    ) = steps.step().let { super.rename(from, to) }

    override fun move(
        from: File,
        to: File,
    ) = steps.step().let { super.move(from, to) }

    override fun delete(file: File) = steps.step().let { super.delete(file) }

    override fun sync(path: File) = steps.step().let { super.sync(path) }
}

/** A step is a statement prepared or stepped. Fails at [steps]' step, and once only when [once] is set. */
class MortalDriver(
    private val steps: Steps,
    private val once: Boolean = false,
    private val inner: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
) : SQLiteDriver {
    private val held = mutableListOf<AutoCloseable>()
    private var isDropped = false

    // Every call into SQLite holds the read side. A handle closed under a call that runs ends the whole test
    // process, and Room looks for changes on a thread that nothing waits for.
    private val calls = ReentrantReadWriteLock()

    /**
     * What the system does for a dead process: its handles on the files are dropped. Room is not asked to close,
     * as it would wait without end for a transaction whose end failed too.
     */
    fun drop() =
        calls.write {
            isDropped = true
            held.asReversed().forEach { runCatching { it.close() } }
            held.clear()
        }

    private fun <T : AutoCloseable> hold(handle: T): T = handle.also { synchronized(held) { held += it } }

    /** [handle], with every call of it seen by [drop]. */
    private inline fun <reified T : AutoCloseable> guarded(handle: T): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, arguments ->
            try {
                calls.read { method.invoke(handle, *arguments.orEmpty()) }
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as T

    // Room looks for changes on a thread that nothing waits for, and rolls back there after an end that failed.
    // It does not catch what that rollback throws, and a later test would be told of it. A dead process may
    // do it: what it restores from a rollback journal, the next opening would restore too.
    private fun step(sql: String) {
        if (sql.startsWith("ROLLBACK") && Thread.currentThread().name.contains("Room Invalidation")) return
        if (once && steps.dead) return
        steps.step()
    }

    override fun open(fileName: String): SQLiteConnection {
        val connection = guarded(hold(inner.open(fileName)))
        return object : SQLiteConnection by connection {
            // Room may be looking for changes on it still, and does not catch what this throws there.
            override fun inTransaction(): Boolean = calls.read { !isDropped && connection.inTransaction() }

            override fun prepare(sql: String): SQLiteStatement {
                step(sql)
                val statement = guarded(calls.read { hold(connection.prepare(sql)) })
                return object : SQLiteStatement by statement {
                    override fun step(): Boolean {
                        this@MortalDriver.step(sql)
                        return statement.step()
                    }
                }
            }
        }
    }
}

class FakePhoneState(
    var writable: Boolean = true,
    private val steps: () -> Steps = { Steps() },
) : PhoneStateRepository {
    override val state = MutableStateFlow(PhoneState())

    override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
        steps().step()
        if (writable) state.value = change(state.value)
        return writable
    }
}

const val NOW = 5_000L

/** One phone's files, over several starts of the app. [flush] as in [TestFiles]. */
class KeeperFixture(
    private val flush: Boolean = true,
) : ExternalResource() {
    private val temporary = TemporaryFolder()
    private val opened = mutableListOf<DatabaseKeeper>()
    private var ids = 0
    private var steps = Steps()
    private var mortals: MortalDriver? = null

    val phone = FakePhoneState { steps }
    val folder: File get() = temporary.root.resolve("databases")
    val damaged: File get() = temporary.root.resolve("damaged")
    val userFile: File get() = folder.resolve("user.db")
    val derivedFile: File get() = folder.resolve("derived.db")
    var now = NOW

    override fun before() = temporary.create()

    override fun after() {
        end()
        temporary.delete()
    }

    /** A new process: what the one before had open is closed. */
    fun start(
        mortal: Steps? = null,
        driver: SQLiteDriver? = null,
        io: CoroutineDispatcher = Dispatchers.IO,
        files: SafeFiles? = null,
    ): DatabaseKeeper {
        end()
        steps = mortal ?: Steps()
        mortals = mortal?.let { MortalDriver(it) }
        val keeper =
            DatabaseKeeper(
                folder = folder,
                damagedFolder = damaged,
                phoneState = phone,
                clock = { now },
                newGenerationId = { "made-up-${++ids}" },
                driver = driver ?: mortals ?: GuardedDriver(BundledSQLiteDriver()),
                files = files ?: mortal?.let { MortalFiles(it, flush) } ?: TestFiles(flush),
                io = io,
            )
        opened += keeper
        return keeper
    }

    /** Removes everything, for the next turn of a loop. */
    fun clear() {
        end()
        temporary.root
            .listFiles()
            .orEmpty()
            .forEach { it.deleteRecursively() }
        phone.state.value = PhoneState()
        phone.writable = true
    }

    private fun end() {
        val dead = mortals?.takeIf { steps.dead }
        if (dead != null) dead.drop() else opened.forEach { it.close() }
        opened.clear()
        mortals = null
    }

    /** The files of the databases, by name, to start from again. */
    fun saved(): Map<String, ByteArray> {
        end()
        return folder.listFiles().orEmpty().associate { it.name to it.readBytes() }
    }

    fun restore(saved: Map<String, ByteArray>) {
        clear()
        folder.mkdirs()
        saved.forEach { (name, bytes) -> folder.resolve(name).writeBytes(bytes) }
    }

    /** A user.db with [notes] notes, filled by an import when [imported], and the app closed again. */
    fun fill(notes: Int = 1) =
        runBlocking {
            val keeper = start()
            keeper.user { database ->
                val dao = database.dao()
                val info = checkNotNull(dao.info())
                dao.putInfo(info.copy(lastChange = 1))
                for (id in 1..notes) {
                    dao.insertNote(
                        note(providerId = id.toLong(), fingerprint = "made-up-$id".repeat(8)),
                    )
                }
            }
            keeper.close()
        }

    /** Marks the first import as finished. */
    fun finishImport() =
        runBlocking {
            val keeper = start()
            keeper.user { database ->
                val info = checkNotNull(database.dao().info())
                database.dao().putInfo(info.copy(importedAt = 1))
            }
            keeper.close()
        }

    fun setAside(): List<File> = damaged.listFiles().orEmpty().sortedBy { it.name.toInt() }
}

fun File.overwrite(
    from: Int,
    count: Int,
) {
    val bytes = readBytes()
    check(bytes.size >= from + count) { "the file is too small for this damage" }
    bytes.fill(0x5A, from, from + count)
    writeBytes(bytes)
}

/** An app whose every statement fails with SQLite's [code]. */
fun KeeperFixture.failing(code: Int): DatabaseKeeper {
    val inner = BundledSQLiteDriver()
    val driver =
        object : SQLiteDriver {
            override fun open(fileName: String): SQLiteConnection {
                val connection = inner.open(fileName)
                return object : SQLiteConnection by connection {
                    override fun prepare(sql: String): SQLiteStatement =
                        throw androidx.sqlite.SQLiteException("Error code: $code, message: made up")
                }
            }
        }
    return start(driver = driver)
}
