// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

class LostDerivedDataTest {
    @get:Rule val app = KeeperFixture()

    private suspend fun DerivedDatabase.mark() = dao().state(SyncKey.IMPORT_TOTAL)

    private fun fill(imported: Boolean) =
        runBlocking {
            app.fill()
            val keeper = app.start()
            keeper.derived { database ->
                database.dao().putState(SyncKey.IMPORT_TOTAL, "kept")
                // Pages enough for damage in the middle of the file.
                database.dao().putState(SyncKey.IMPORT_POSITION, "made up ".repeat(4_000))
            }
            keeper.close()
            if (imported) app.finishImport()
            assertNull(lostAt())
        }

    private fun onFile(sql: String) {
        val connection = BundledSQLiteDriver().open(app.derivedFile.path)
        connection.execSQL(sql)
        connection.close()
    }

    private val losses: Map<String, () -> Unit> =
        mapOf(
            "header overwritten" to { app.derivedFile.overwrite(0, 100) },
            "missing" to { check(app.derivedFile.delete()) },
            "empty" to { app.derivedFile.writeBytes(ByteArray(0)) },
            "cut inside the header" to { app.derivedFile.writeBytes(app.derivedFile.readBytes().copyOf(50)) },
            "of a newer version" to { onFile("PRAGMA user_version = 99") },
            "with a table that is not as expected" to {
                onFile("DROP TABLE message")
                onFile("UPDATE room_master_table SET identity_hash = 'made up'")
            },
        )

    private fun lostAt() = runBlocking { app.start().user { it.dao().info() }?.derivedLostAt }

    @Test
    fun everyLossAfterAnImportIsNotedAndANewFileMade() {
        for ((name, lose) in losses) {
            app.clear()
            fill(imported = true)
            lose()

            val keeper = app.start()

            assertNull(name, runBlocking { keeper.derived { it.mark() } })
            assertEquals(name, 0, runBlocking { keeper.derived { it.dao().count() } })
            assertEquals(name, NOW, lostAt())
            assertEquals(name, emptyList<File>(), app.setAside())
        }
    }

    @Test
    fun aLossBeforeTheFirstImportEndedIsNotNoted() {
        for ((name, lose) in losses) {
            app.clear()
            fill(imported = false)
            lose()

            assertEquals(name, 0, runBlocking { app.start().derived { it.dao().count() } })
            assertNull(name, lostAt())
        }
    }

    @Test
    fun damageMetByAQueryRemakesTheFile() =
        runBlocking {
            fill(imported = true)
            val keeper = app.start()
            keeper.derived { it.dao().count() }
            app.derivedFile.overwrite(4096, app.derivedFile.length().toInt() - 4096)

            val first = keeper.derived { database -> SyncKey.entries.map { database.dao().state(it) } }

            assertNull(first)
            assertNull(keeper.derived { it.mark() })
            assertEquals(NOW, lostAt())
        }

    @Test
    fun whileTheDecisionsCannotBeReadTheDerivedFileIsLeft() =
        runBlocking {
            fill(imported = true)
            app.userFile.writeText("made up ".repeat(1_000))
            app.phone.writable = false
            app.derivedFile.writeText("also made up ".repeat(1_000))
            val bytes = app.derivedFile.readBytes()

            assertNull(app.start().derived { it.dao().count() })

            assertArrayEquals(bytes, app.derivedFile.readBytes())
        }

    @Test
    fun aFullDiskOrAReadErrorIsNotALoss() {
        for (code in listOf(5, 6, 7, 8, 10, 13, 14, 778)) {
            app.clear()
            fill(imported = true)
            val bytes = app.derivedFile.readBytes()
            val keeper = app.failing(code)

            assertNull("code $code", runBlocking { keeper.derived { it.dao().count() } })
            assertNull("code $code", runBlocking { keeper.user { it.dao().info() } })

            keeper.close()
            assertArrayEquals("code $code", bytes, app.derivedFile.readBytes())
            assertEquals("code $code", emptyList<File>(), app.setAside())
            assertNull("code $code", lostAt())
            assertNotNull("code $code", runBlocking { app.start().derived { it.mark() } })
        }
    }

    @Test
    fun aCancellationWhileOpeningIsNotALoss() {
        fill(imported = true)
        val bytes = app.derivedFile.readBytes()
        val cancelling =
            HookedDriver(onStep = { if (it.startsWith("SELECT COUNT(*) FROM message")) throw CancellationException() })

        assertThrows(CancellationException::class.java) {
            runBlocking { app.start(driver = cancelling).derived { it.dao().count() } }
        }

        assertArrayEquals(bytes, app.derivedFile.readBytes())
        assertNull(lostAt())
    }
}
