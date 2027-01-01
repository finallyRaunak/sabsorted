package com.itoolverse.sabsorted.data.db

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

private const val PAGE = 4096
private const val NOTES = 200

private const val INTERIOR_TABLE_PAGE: Byte = 5
private const val RIGHT_MOST_POINTER = 8

/** Points the last branch of an interior page past the end of the file. */
private fun breakAPagePointer(file: File) {
    val bytes = file.readBytes()
    val page = (PAGE until bytes.size step PAGE).first { bytes[it] == INTERIOR_TABLE_PAGE }
    bytes.fill(0x7F, page + RIGHT_MOST_POINTER, page + RIGHT_MOST_POINTER + Int.SIZE_BYTES)
    file.writeBytes(bytes)
}

/** The ways user.db can be found damaged. Each leaves it as the damage did. */
internal val DAMAGES: Map<String, (File) -> Unit> =
    mapOf(
        "header overwritten" to { it.overwrite(0, 100) },
        "a middle page overwritten" to { it.overwrite(2 * PAGE, PAGE) },
        "a broken page pointer" to ::breakAPagePointer,
        "cut short" to { it.writeBytes(it.readBytes().copyOf(it.length().toInt() / 2)) },
        "cut inside the header" to { it.writeBytes(it.readBytes().copyOf(50)) },
        "empty" to { it.writeBytes(ByteArray(0)) },
        "not a database" to { it.writeText("made up ".repeat(1_000)) },
    )

class DamagedDecisionsTest {
    @get:Rule val app = KeeperFixture()

    private suspend fun DatabaseKeeper.info() = user { it.dao().info() }

    private suspend fun allNotes(database: UserDatabase) = database.dao().notesChangedAt(1, 0, NOTES + 1)

    /** A damaged file is kept byte for byte, a new one with a new id takes its place, and the person is told. */
    @Test
    fun everyKindOfDamageSetsTheDecisionsAsideAsTheyWere() {
        for ((name, damage) in DAMAGES) {
            app.clear()
            app.fill(NOTES)
            val oldId = runBlocking { app.start().info()?.generationId }
            app.start().close()
            damage(app.userFile)
            val bytes = app.userFile.readBytes()

            val info = runBlocking { app.start().info() }

            assertNotNull(name, info)
            assertNotEquals(name, oldId, info?.generationId)
            assertArrayEquals(
                name,
                bytes,
                app
                    .setAside()
                    .single()
                    .resolve("user.db")
                    .readBytes(),
            )
            assertEquals(name, NOW, app.phone.state.value.userDataSetAsideAt)
        }
    }

    /** What is binned from then on is not removed by a limit that was confirmed for what is gone. */
    @Test
    fun theBinIsNotEmptiedByItselfAfterTheDecisionsWereSetAside() =
        runBlocking {
            app.fill()
            app.phone.update { it.copy(confirmedBinLimit = BinLimit.entries.first()) }
            app.userFile.writeText("made up damage ".repeat(500))

            app.start().info()

            assertEquals(1, app.setAside().size)
            assertTrue(app.phone.state.value.purgeSuspended)
            assertNull(app.phone.state.value.confirmedBinLimit)
        }

    @Test
    fun twoDamagesInARowGiveTwoFolders() {
        app.fill()
        app.userFile.writeText("first made up damage ".repeat(500))
        runBlocking { app.start().info() }
        app.start().close()
        app.userFile.writeText("second made up damage ".repeat(500))
        runBlocking { app.start().info() }

        val kept = app.setAside().map { it.resolve("user.db").readText().substringBefore(' ') }
        assertEquals(listOf("first", "second"), kept)
    }

    @Test
    fun aStaleJournalBesideAHealthyFileLeavesItWhereItIs() =
        runBlocking {
            app.fill(NOTES)
            app.folder.resolve("user.db-journal").writeText("made up ".repeat(200))

            val keeper = app.start()

            assertEquals(NOTES, keeper.user { allNotes(it).size })
            assertEquals(emptyList<File>(), app.setAside())
            assertNull(app.phone.state.value.userDataSetAsideAt)
        }

    @Test
    fun theFilesBesideADamagedDatabaseGoWithIt() {
        app.fill()
        app.userFile.writeBytes(ByteArray(0))
        val beside = listOf("user.db-journal", "user.db-wal", "user.db-shm")
        beside.forEach { app.folder.resolve(it).writeText("made up $it") }

        runBlocking { app.start().info() }

        val folder = app.setAside().single()
        beside.forEach { assertEquals("made up $it", folder.resolve(it).readText()) }
    }

    @Test
    fun damageMetByAQuerySetsTheFileAsideAndTheCallerGetsNothing() =
        runBlocking {
            app.fill(NOTES)
            val keeper = app.start()
            keeper.info()
            app.userFile.overwrite(PAGE, app.userFile.length().toInt() - PAGE)
            val bytes = app.userFile.readBytes()

            val answer = keeper.user { allNotes(it).size }

            assertNull(answer)
            assertArrayEquals(
                bytes,
                app
                    .setAside()
                    .single()
                    .resolve("user.db")
                    .readBytes(),
            )
            assertEquals(NOW, app.phone.state.value.userDataSetAsideAt)
            assertEquals(0, keeper.user { allNotes(it).size })
        }

    @Test
    fun aFileOfANewerVersionIsNeitherUsedNorMoved() =
        runBlocking {
            app.fill()
            BundledSQLiteDriver().open(app.userFile.path).run {
                prepare("PRAGMA user_version = 99").use { it.step() }
                close()
            }
            val bytes = app.userFile.readBytes()

            val keeper = app.start()

            assertNull(keeper.info())
            assertNull(keeper.info())
            assertArrayEquals(bytes, app.userFile.readBytes())
            assertEquals(emptyList<File>(), app.setAside())
            assertNull(app.phone.state.value.userDataSetAsideAt)
        }

    @Test
    fun whileThePersonCannotBeToldThereIsNoNewDatabase() =
        runBlocking {
            app.fill()
            app.userFile.writeText("made up ".repeat(1_000))
            val keeper = app.start()
            app.phone.writable = false

            assertNull(keeper.info())
            assertNull(keeper.info())
            assertTrue(!app.userFile.exists())

            app.phone.writable = true
            assertNotNull(keeper.info())
            assertEquals(NOW, app.phone.state.value.userDataSetAsideAt)
            assertEquals(1, app.setAside().size)
        }

    @Test
    fun aFirstStartMakesBothWithoutTellingAnything() =
        runBlocking {
            val keeper = app.start()

            assertNotNull(keeper.derived { it.dao().count() })
            assertEquals("made-up-1", keeper.info()?.generationId)
            assertNull(keeper.info()?.derivedLostAt)
            assertNull(app.phone.state.value.userDataSetAsideAt)
            assertEquals("made-up-1", app.start().info()?.generationId)
        }

    @Test
    fun aMissingFileBesideDerivedDataOfAnEarlierOneIsTold() =
        runBlocking {
            app.fill()
            app.start().derived { it.dao().putState(SyncKey.GENERATION_ID, "old") }
            app.start().close()
            app.userFile.delete()

            assertNotNull(app.start().info())

            assertEquals(NOW, app.phone.state.value.userDataSetAsideAt)
        }

    @Test
    fun aMissingFileBesideDamagedDerivedDataIsTold() =
        runBlocking {
            app.fill()
            app.start().derived { it.dao().count() }
            app.start().close()
            app.userFile.delete()
            app.derivedFile.writeText("made up ".repeat(1_000))

            assertNotNull(app.start().info())

            assertEquals(NOW, app.phone.state.value.userDataSetAsideAt)
        }

    /** A write cut off half way leaves a journal that SQLite must play back: that is not damage. */
    @Test
    fun aJournalOfAProcessThatEndedMidWriteIsPlayedBackAndNothingIsMoved() =
        runBlocking {
            app.fill(NOTES)
            app.start().close()
            val journal = app.folder.resolve("user.db-journal")
            val writer = BundledSQLiteDriver().open(app.userFile.path)
            writer.execSQL("PRAGMA journal_mode = TRUNCATE")
            writer.execSQL("PRAGMA cache_size = 1")
            writer.execSQL("BEGIN IMMEDIATE")
            writer.execSQL("UPDATE message_decision SET fingerprint = fingerprint || 'cut off'")
            val half = app.userFile.readBytes()
            val log = journal.readBytes()
            writer.execSQL("ROLLBACK")
            writer.close()
            app.userFile.writeBytes(half)
            journal.writeBytes(log)

            val prints = app.start().user { database -> allNotes(database).map { it.fingerprint } }

            assertEquals(NOTES, prints?.size)
            assertEquals(0, prints?.count { "cut off" in it })
            assertEquals(emptyList<File>(), app.setAside())
        }

    @Test
    fun damageMetOnlyAsRoomOpensTheFileGivesTheSameCallTheNewOne() =
        runBlocking {
            app.fill()
            var damages = 1
            val driver =
                HookedDriver(onStep = {
                    if (it.startsWith("SELECT * FROM db_info") &&
                        damages-- > 0
                    ) {
                        throw sqliteError(11)
                    }
                })

            assertNotNull(app.start(driver = driver).user { it.dao().info() })

            assertEquals(1, app.setAside().size)
        }
}
