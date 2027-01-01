// A restore goes through every message of a file, so no search of its working file may look through all the
// others for each one: with that, a restore of many messages stands still. SQLite is asked how it runs each.

package com.itoolverse.sabsorted.backup.restore

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.fake.RecordingDriver
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

// Searches made once in a run, which may look at every row.
private val ONCE_A_RUN =
    listOf(
        "SELECT COUNT(*) FROM file",
        "SELECT COUNT(*) FROM phone",
        "SELECT n FROM file ORDER BY n LIMIT 1 OFFSET ?",
    )

// The whole of a table, or all of one kind of message.
private val LOOKS_THROUGH_ALL = listOf("SCAN", "(kind=?)", "(kind=? AND id>?)", "(kind=? AND rowid>?)", "AUTOMATIC")

class ScratchPlanTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val driver = RecordingDriver()

    @Test
    fun noSearchOfARestoreLooksThroughEveryMessage() =
        world.run {
            this.driver = this@ScratchPlanTest.driver
            restart()
            everyWayOfPairing()
            anXmlFile()

            val path = File(scratchFolder, "plans.db")
            val asked =
                this@ScratchPlanTest
                    .driver.statements
                    .distinct()
                    .filter { sql -> listOf("SELECT", "UPDATE", "DELETE").any(sql::startsWith) }
            val slow =
                Scratch.open(BundledSQLiteDriver(), path).use {
                    val connection = BundledSQLiteDriver().open(path.path)
                    asked
                        .filterNot { sql -> ONCE_A_RUN.any(sql::startsWith) }
                        .filter { sql ->
                            connection.prepare("EXPLAIN QUERY PLAN $sql").use { plan ->
                                var isSlow = false
                                while (plan.step()) {
                                    val line = plan.getText(plan.getColumnCount() - 1)
                                    isSlow = isSlow || LOOKS_THROUGH_ALL.any(line::contains)
                                }
                                isSlow
                            }
                        }.also { connection.close() }
                }

            assertEquals(emptyList<String>(), slow)
            listOf(
                "print = ? AND paired",
                "bare = ? AND paired",
                "xml_print = ? AND paired",
                "fp = ? AND print > ?",
                "date_ms >= ?",
                "FROM fit t",
                "FROM compatible t",
                "FROM crowded",
                "SET pair_id = -1",
                "CROSS JOIN note",
                "FROM orphan",
            ).forEach { wanted -> assertEquals(wanted, true, asked.any { wanted in it }) }
        }

    private suspend fun RestoreWorld.everyWayOfPairing() {
        val national = phoneSender(2).removePrefix("+91")
        sync.store.add(storedSms(1, national, "Made-up compatible", TIME))
        // More that could be one record than are told apart.
        repeat(40) { sync.store.add(storedSms(it + 2L, phoneSender(3), "Made-up crowd", TIME + it * 10)) }
        val parties = listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, ""))
        sync.store.add(storedMms(1, parties = parties, dateMs = TIME, parts = listOf(textPart(0, "Made-up bare"))))
        val video = FilePart(1, "video/mp4", null, null, 40_000_000, leftOut = true)
        file(
            sms(1, "Made-up compatible", phoneSender(2), TIME),
            sms(2, "Made-up crowd", phoneSender(3), TIME + 5),
            mms(3, listOf(text(0, "Made-up bare")), date = TIME),
            mms(4, listOf(text(0, "Made-up fit"), video), date = TIME),
            sms(5, "Made-up added"),
            BackupRecord.MessageNote(n = 5, binAt = TIME, archivedAt = TIME, markedSpamAt = TIME),
        )
        restore()
    }

    private suspend fun RestoreWorld.anXmlFile() {
        sync.store.add(storedSms(100, body = "Made-up \u0001 bell", dateMs = TIME))
        file(sms(1, "Made-up \uFFFD bell", date = TIME))
        restore(RestoreSource.XML)
    }
}
