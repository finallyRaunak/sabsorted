// Removal, backup, restore, XML import and export of one process, joined as RemovalModule, BackupModule,
// RestoreModule and LongWork join them.

package com.itoolverse.sabsorted.messaging.sequence

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.PhoneExportContent
import com.itoolverse.sabsorted.backup.StoredUnsentStates
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.restore.RESTORE_ROOM_WORK
import com.itoolverse.sabsorted.backup.restore.RestoreData
import com.itoolverse.sabsorted.backup.restore.RestoreEngine
import com.itoolverse.sabsorted.backup.restore.RestoreHost
import com.itoolverse.sabsorted.backup.restore.RestorePhone
import com.itoolverse.sabsorted.backup.restore.StoredRestoreFiles
import com.itoolverse.sabsorted.backup.restore.scheduleRestore
import com.itoolverse.sabsorted.backup.restore.scheduleRestoreWhenRoom
import com.itoolverse.sabsorted.backup.run.BackupAlerts
import com.itoolverse.sabsorted.backup.run.RunnerParts
import com.itoolverse.sabsorted.backup.run.StepBackupRunner
import com.itoolverse.sabsorted.backup.run.SwitchedBackups
import com.itoolverse.sabsorted.backup.xml.XmlExporter
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.backup.xml.asXmlKeeps
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.store.AddingStore
import com.itoolverse.sabsorted.data.store.AndroidAddingStore
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.sync.UnmatchedNotes
import com.itoolverse.sabsorted.di.LongWork
import com.itoolverse.sabsorted.di.RestoreStart
import com.itoolverse.sabsorted.messaging.receive.ClockWatch
import com.itoolverse.sabsorted.messaging.send.Forgotten
import com.itoolverse.sabsorted.removal.BackupPause
import com.itoolverse.sabsorted.removal.DownloadEnder
import com.itoolverse.sabsorted.removal.MessageRemoval
import com.itoolverse.sabsorted.removal.PhoneTime
import com.itoolverse.sabsorted.removal.RemovalParts
import com.itoolverse.sabsorted.removal.RemovalSends
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.time.ZoneId
import java.time.ZoneOffset

@Suppress("LongParameterList") // Each is a part of the app they are joined to.
internal class LongSide(
    phone: Phone,
    private val long: LongPhone,
    data: DataParts,
    receive: ReceiveSide,
    send: SendSide,
    clock: ClockWatch,
    app: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    keeper: suspend () -> Unit,
) {
    val locks = Locks()
    private val databases = data.databases
    val content = PhoneContentStore(phone)
    val adding: AddingStore =
        AndroidAddingStore(
            phone.access,
            PhoneAddingTables(phone) { kind, id -> phone.onAdded(kind, id) },
        )
    private val phoneClock =
        object : PhoneClock {
            override fun nowMs() = phone.now

            override fun zone(): ZoneId = ZoneOffset.UTC
        }
    private val unsent = StoredUnsentStates(databases)
    private val spool = File(phone.folder, "backup_spool")
    val phoneContent = PhoneContent(data.store, content, unsent, data.numbers::now, spool)
    val runnerParts =
        RunnerParts(
            databases = databases,
            content = phoneContent,
            places = long.folder,
            keyFile = long.keyFile,
            access = phone.access,
            settings = phone.settings,
            notes = long.notes,
            alerts = BackupAlerts({ receive.alerts }, phone.phoneState),
            locks = locks,
            clock = phoneClock,
            appVersion = "7",
            notSaved = { receive.held.list().count { !it.isStored } },
        )
    val runner = StepBackupRunner(runnerParts, dispatcher)
    val backups =
        SwitchedBackups(
            runner = runner,
            parts = runnerParts,
            keys = long.keyMaker,
            phone = phone.phoneState,
            jobs = long.scheduler,
            scope = app,
            dispatcher = dispatcher,
            work = dispatcher,
        )
    val removal =
        MessageRemoval(
            RemovalParts(
                databases = databases,
                store = data.store,
                removing = PhoneRemovingStore(phone) { phone.onRemoved(it) },
                access = phone.access,
                phoneState = phone.phoneState,
                settings = phone.settings,
                ownNumbers = data.numbers::now,
                writerLock = data.writerLock,
                decisionLock = data.decisionLock,
                catchUp = data.catchUp,
                locks = locks,
                downloads = DownloadEnder { message, stillDue -> send.downloader.end(message, stillDue) },
                sends =
                    object : RemovalSends {
                        override suspend fun forget(
                            ref: com.itoolverse.sabsorted.data.model.MessageRef,
                            exactPrint: String,
                        ): Forgotten {
                            phone.gate("forget")
                            return send.sender.forget(ref, exactPrint)
                        }

                        override suspend fun look() = send.failed.look()
                    },
                removeAlert = { receive.alerts.remove(it) },
                backups =
                    object : BackupPause {
                        override suspend fun <T> stopFor(work: suspend () -> T): T = runner.stopFor(work)
                    },
                isRestoring = { databases.requireUser { it.restores().unfinished() }.isNotEmpty() },
                clock = clock,
                time = PhoneTime({ phone.now }, phone.clock::now, { phone.boot }),
                bin = {
                    phone.onOldCodes()
                    data.decisionWriter.moveOldCodesToBin(it)
                    data.catchUp.run()
                },
                tidyIndex = { data.writerLock.withLock { data.cleaner.run() } },
            ),
        )

    private val work = File(phone.folder, "restore").apply { mkdirs() }

    private fun bytesOf(uri: String) =
        (long.folder.files[uri]?.bytes ?: long.exports[uri])?.let(::ByteArrayInputStream)
            ?: throw FileNotFoundException()

    private val files =
        StoredRestoreFiles(
            reader = BackupReader(),
            wrapper = long.wrapper,
            stream = { bytesOf(it) },
            xml = { open -> XmlSource(open, work) },
        )
    val engine =
        RestoreEngine(
            RestorePhone(
                store = data.store,
                adding = adding,
                access = phone.access,
                clock = phoneClock,
                formatter = phone.facts,
                ownNumbers = data.numbers::now,
                freeBytes = { Long.MAX_VALUE },
            ),
            RestoreData(
                databases = databases,
                writer = data.writer,
                rebuild = data.rebuild::run,
                lock = data.writerLock,
                catchUp = data.catchUp,
                lightPass = data.pass::run,
                unmatched = {
                    UnmatchedNotes(data.store, databases, data.writer, phone.facts, data.numbers::now).tryAgain()
                },
                phoneState = phone.phoneState,
                settings = phone.settings,
            ),
            RestoreHost(
                files = files,
                locks = locks,
                folder = work,
                driver = BundledSQLiteDriver(),
                xmlKeeps = ::asXmlKeeps,
                schedule = {
                    phone.gate("schedule")
                    scheduleRestore(phone.work)
                },
                withBackupStopped = { work -> runner.stopFor(work) },
                waitForRoom = { scheduleRestoreWhenRoom(phone.work, it) },
                dropRoomWait = { phone.work.cancel(RESTORE_ROOM_WORK) },
                refreshAlerts = keeper,
            ),
            dispatcher,
        )
    val export =
        XmlExporter(
            PhoneExportContent(data.store, content, unsent, data.numbers::now, File(phone.folder, "export_spool")),
            { phone.now },
            ZoneOffset.UTC,
        )
    val longWork =
        LongWork(
            app,
            { removal },
            { RestoreStart(engine, phone.work) },
            { backups },
        )
}
