package com.itoolverse.sabsorted.messaging.mms

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.sync.UniqueWork
import com.itoolverse.sabsorted.parser.MessageSorter

/** Ends the process. An Error, so that nothing of ours takes it for a failure to handle. */
internal class Killed : Error("made-up death")

/** One database in memory that outlives the process. */
internal class MemoryDisk : SQLiteDriver {
    private var connection: SQLiteConnection? = null

    override fun open(fileName: String): SQLiteConnection {
        val kept = connection ?: BundledSQLiteDriver().open(":memory:").also { connection = it }
        // What a process that died had not committed is gone.
        runCatching { kept.execSQL("ROLLBACK") }
        return object : SQLiteConnection by kept {
            override fun close() = Unit
        }
    }

    fun close() {
        connection?.close()
    }
}

// Made once: its rules are costly to prepare.
internal val SORTER by lazy { MessageSorter() }

internal object NoNumbers : NumberFormatter {
    override fun toE164(
        number: String,
        countryIso: String,
    ): String? = null
}

/** The job of WorkManager, noted and not run. */
internal class NotedWork : UniqueWork {
    var request: OneTimeWorkRequest? = null
    var name: String? = null
    val policies = mutableListOf<ExistingWorkPolicy>()
    var cancels = 0

    /** The job that stands under each name. */
    val pending = mutableMapOf<String, OneTimeWorkRequest>()

    /** Every job that was asked for. */
    val asked = mutableListOf<Pair<String, OneTimeWorkRequest>>()

    override fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        this.name = name
        policies += policy
        asked += name to request
        this.request = request
        pending[name] = request
    }

    override fun cancel(name: String) {
        cancels++
        request = null
        pending.remove(name)
    }

    val delayMs get() = request?.workSpec?.initialDelay
}

internal fun DownloadWorld.watched(store: FetchedStore) =
    object : FetchedStore by store {
        override fun insertDraft(
            content: com.itoolverse.sabsorted.data.store.FetchedContent,
            writeId: String,
        ) = around { store.insertDraft(content, writeId) }

        override fun fill(
            id: Long,
            content: com.itoolverse.sabsorted.data.store.FetchedContent,
        ) = around { store.fill(id, content) }

        override fun moveToInbox(
            id: Long,
            writeId: String,
            seen: Boolean,
        ) = around { store.moveToInbox(id, writeId, seen) }

        override fun deleteDraft(
            id: Long,
            writeId: String,
        ) = around { store.deleteDraft(id, writeId) }

        override fun deleteNotice(notice: com.itoolverse.sabsorted.data.store.WaitingNotice) =
            around { store.deleteNotice(notice) }
    }

internal fun DownloadWorld.watchedPort() =
    object : MmsPort by port {
        override fun fetch(
            location: String,
            file: String,
            subId: Int?,
            address: MmsAddress,
        ) = around { port.fetch(location, file, subId, address) }

        override fun send(
            file: String,
            location: String,
            subId: Int?,
            address: MmsAddress,
        ) = around { port.send(file, location, subId, address) }
    }

internal fun DownloadWorld.watched(inner: MmsFiles) =
    object : MmsFiles by inner {
        override fun write(
            name: String,
            bytes: ByteArray,
        ) = around { !name.startsWith(refusedFiles) && inner.write(name, bytes) }

        override fun delete(name: String) = around { inner.delete(name) }
    }
