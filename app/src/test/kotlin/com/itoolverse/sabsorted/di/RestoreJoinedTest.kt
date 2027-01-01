package com.itoolverse.sabsorted.di

import android.content.Context
import android.content.ContextWrapper
import com.itoolverse.sabsorted.backup.Locks
import com.itoolverse.sabsorted.backup.restore.RestoreData
import com.itoolverse.sabsorted.backup.restore.RestorePhone
import com.itoolverse.sabsorted.backup.restore.RestoreWorld
import com.itoolverse.sabsorted.backup.restore.sms
import com.itoolverse.sabsorted.backup.run.BackupRunner
import com.itoolverse.sabsorted.backup.run.FakeFile
import com.itoolverse.sabsorted.backup.run.FakeFolder
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.BackupFileRow
import dagger.Lazy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

/** How the module joins a restore to the backup: a wrong join leaves every part right by itself. */
class RestoreJoinedTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun context(folder: File): Context =
        object : ContextWrapper(null) {
            override fun getNoBackupFilesDir() = folder
        }

    @Test
    fun aRestoreThatGoesOnStopsTheBackup() =
        world.run {
            file(sms(1))
            check(engine.begin(look(), false))
            var stopped = 0
            val runner =
                object : BackupRunner {
                    override suspend fun run(
                        reason: RunReason,
                        outOfTime: () -> Boolean,
                    ): RunEnd = RunEnd.NotWanted

                    override suspend fun <T> stopFor(work: suspend () -> T): T {
                        stopped++
                        return work()
                    }
                }
            val phone =
                RestorePhone(
                    sync.store,
                    adding,
                    sync.phone,
                    sync.phone,
                    sync.phone,
                    { OwnNumbers() },
                    { Long.MAX_VALUE },
                )
            val data =
                RestoreData(
                    sync.databases,
                    sync.writer,
                    rebuild = { PassEnd.CLEAN },
                    sync.lock,
                    sync.catchUp,
                    lightPass = { PassEnd.CLEAN },
                    unmatched = { PassEnd.CLEAN },
                    sync.phoneState,
                    settings,
                )
            // Without the role the run waits at once: only how it begins is asked here.
            sync.phone.ready = false

            RestoreModule
                .restoreEngine(
                    context(scratchFolder),
                    phone,
                    data,
                    files,
                    Locks(),
                    Lazy { runner },
                    Lazy { error("no alerts here") },
                ).goOn()

            assertEquals(1 to "NO_ROLE", stopped to problem())
        }

    @Test
    fun theFinderIsGivenThisInstallsRecords() =
        world.run {
            val folder = FakeFolder()
            val name = "sabsorted-backup-2027-01-01-0000.ssbak"
            folder.files["made-up:1"] = FakeFile(name, byteArrayOf(1, 2, 3), isPublished = true)
            sync.user.backups().insert(
                BackupFileRow(name = name, uri = "made-up:1", createdAt = 1, isProtected = false),
            )

            val found = RestoreModule.backupFinder(folder, sync.databases).find()

            assertEquals(0, found.newestFirst.size)
        }
}
