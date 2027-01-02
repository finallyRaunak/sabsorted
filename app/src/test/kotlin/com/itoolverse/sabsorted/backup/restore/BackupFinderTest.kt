package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.run.BackupPlaces
import com.itoolverse.sabsorted.backup.run.FakeFile
import com.itoolverse.sabsorted.backup.run.FakeFolder
import com.itoolverse.sabsorted.backup.run.FoundFiles
import com.itoolverse.sabsorted.data.user.BackupFileRow
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset

private const val DAY = 86_400_000L

/** 2027-01-01 00:00 UTC. */
private const val NEW_YEAR = 1_798_761_600_000L

private fun backup(madeAt: Long): ByteArray {
    val out = ByteArrayOutputStream()
    BackupWriter(out, Protection.None, madeAt, "1.0.0").use {
        it.write(BackupRecord.Manifest(madeAt, "1.0.0", ruleVersion = 1, recipe = 1))
        it.finish()
    }
    return out.toByteArray()
}

private fun named(time: String) = "sabsorted-backup-$time.ssbak"

class BackupFinderTest {
    private val folder = FakeFolder()

    private fun put(
        name: String,
        bytes: ByteArray,
    ): String {
        val uri = "made-up:${folder.files.size}"
        folder.files[uri] = FakeFile(name, bytes, isPublished = true)
        return uri
    }

    private var records = listOf<BackupFileRow>()

    private fun finder(places: BackupPlaces = folder) =
        BackupFinder(places, Dispatchers.Unconfined, { records }, { ZoneOffset.UTC })

    private fun names(places: BackupPlaces = folder) = runBlocking { finder(places).find() }.newestFirst.map { it.name }

    private fun file(uri: String) = FileToRestore(RestoreSource.BACKUP, uri)

    @Test
    fun theTimeInTheHeaderCountsAndNotTheName() {
        put(named("2027-03-01-0900"), backup(NEW_YEAR))
        put(named("2027-01-01-0900"), backup(NEW_YEAR + DAY))

        val found = runBlocking { finder().find() }.newestFirst

        assertEquals(listOf(named("2027-01-01-0900"), named("2027-03-01-0900")), found.map { it.name })
        assertEquals(listOf<Long?>(NEW_YEAR + DAY, NEW_YEAR), found.map { it.madeAtMs })
        assertEquals(RestoreSource.BACKUP, found.first().file.source)
    }

    // A newer version's file and a damaged one are still offered, so that the person is told of them.
    @Test
    fun aHeaderThatCannotBeReadGoesByTheTimeInTheName() {
        val newer = backup(NEW_YEAR).also { it[6] = 2 }
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        put(named("2027-01-03-0000"), newer)
        put(named("2027-01-02-0000"), backup(NEW_YEAR).copyOf(20))
        put(named("made-up"), backup(NEW_YEAR).copyOf(20))

        val found = runBlocking { finder().find() }.newestFirst

        val order = listOf("2027-01-03-0000", "2027-01-02-0000", "2027-01-01-0000", "made-up").map(::named)
        assertEquals(order, found.map { it.name })
        assertEquals(NEW_YEAR + 2 * DAY, found.first().madeAtMs)
        assertNull(found.last().madeAtMs)
    }

    @Test
    fun aFileWhoseFirstBytesAreWrongIsStillOffered() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val newest = put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY).also { it[0] = 0 })

        assertEquals(listOf("2027-01-02-0000", "2027-01-01-0000").map(::named), names())
        val older = runBlocking { finder().olderThan(file(newest)) }
        assertEquals(named("2027-01-01-0000"), older?.name)
    }

    @Test
    fun aFileWhoseBackupWasNotFinishedIsNotOffered() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        folder.files["made-up:pending"] =
            FakeFile(named("2027-01-02-0000"), backup(NEW_YEAR + DAY), isPublished = false)

        assertEquals(listOf(named("2027-01-01-0000")), names())
    }

    @Test
    fun onlyOurNamesAndNoEmptyFilesAreListed() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        put("sabsorted-backup-2027-01-02-0000 (1).ssbak", backup(NEW_YEAR + DAY))
        put(named("2027-02-01-0000"), ByteArray(0))
        put(".pending-1-" + named("2027-02-03-0000"), backup(NEW_YEAR + 40 * DAY))
        put("made-up.ssbak", backup(NEW_YEAR + 40 * DAY))
        put("sabsorted-backup-2027-02-04-0000.txt", backup(NEW_YEAR + 40 * DAY))

        assertEquals(listOf("sabsorted-backup-2027-01-02-0000 (1).ssbak", named("2027-01-01-0000")), names())
    }

    @Test
    fun aFileThatCannotBeOpenedIsLast() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val refused = put(named("2027-03-01-0000"), backup(NEW_YEAR + 60 * DAY))
        val gone = put(named("2027-02-01-0000"), backup(NEW_YEAR + 30 * DAY))
        val places =
            object : BackupPlaces by folder {
                override fun open(uri: String) =
                    when (uri) {
                        refused -> throw SecurityException("made-up")
                        gone -> null
                        else -> folder.open(uri)
                    }
            }

        val order = listOf("2027-01-01-0000", "2027-03-01-0000", "2027-02-01-0000").map(::named)
        assertEquals(order, names(places))
    }

    // As a picked folder or Documents on an older Android show a file that is still being written.
    @Test
    fun aFileOurOwnRecordCallsUnfinishedIsNotOffered() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val half = put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY).copyOf(20))
        put(named("2027-01-03-0000"), backup(NEW_YEAR + 2 * DAY))
        records =
            listOf(
                record(named("2027-01-02-0000"), half, verifiedAt = null),
                // Made, and its address not saved yet.
                record(named("2027-01-03-0000"), uri = null, verifiedAt = null),
            )

        assertEquals(listOf(named("2027-01-01-0000")), names())
    }

    // A record of a good file, or of one elsewhere that had the name, hides nothing.
    @Test
    fun onlyTheRecordedFileItselfIsLeftOut() {
        val good = put(named("2027-01-01-0000"), backup(NEW_YEAR))
        put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY))
        records =
            listOf(
                record(named("2027-01-01-0000"), good, verifiedAt = NEW_YEAR),
                record(named("2027-01-02-0000"), "made-up:elsewhere", verifiedAt = null),
            )

        assertEquals(listOf("2027-01-02-0000", "2027-01-01-0000").map(::named), names())
    }

    // As a file made by path on Android 8 or 9 and listed through the picked folder, or a folder picked again.
    @Test
    fun anUnfinishedFileUnderAnotherAddressIsKnownByItsNameAndItsTime() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY))
        records = listOf(record(named("2027-01-02-0000"), "file:made-up", null, NEW_YEAR + DAY))

        assertEquals(listOf(named("2027-01-01-0000")), names())
    }

    // Another backup of the name, and one whose time cannot be told, are offered: the look at it tells the rest.
    @Test
    fun aFileThatMayBeAnotherIsOffered() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY).copyOf(20))
        records =
            listOf(
                record(named("2027-01-01-0000"), "file:made-up", null, NEW_YEAR + 1),
                record(named("2027-01-02-0000"), "file:other", null, NEW_YEAR + DAY),
            )

        assertEquals(listOf("2027-01-02-0000", "2027-01-01-0000").map(::named), names())
    }

    // A run may start between the listing and the reading of the records, never the other way round.
    @Test
    fun aFileMadeWhileTheFolderIsListedIsKnownAsUnfinished() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val places =
            object : BackupPlaces by folder {
                override fun find(): FoundFiles {
                    val uri = put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY))
                    records = listOf(record(named("2027-01-02-0000"), uri, null, NEW_YEAR + DAY))
                    return folder.find()
                }
            }

        assertEquals(listOf(named("2027-01-01-0000")), names(places))
    }

    private fun record(
        name: String,
        uri: String?,
        verifiedAt: Long?,
        createdAt: Long = NEW_YEAR,
    ) = BackupFileRow(name = name, uri = uri, createdAt = createdAt, verifiedAt = verifiedAt, isProtected = false)

    // The second look at a file with wrong first bytes, to tell whether it is empty, may find it gone.
    @Test
    fun aFileThatGoesAwayWhileLookedAtDoesNotStopTheSearch() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val wrong = put(named("2027-01-02-0000"), byteArrayOf(1))
        listOf(
            { throw java.io.FileNotFoundException("made-up") },
            { throw SecurityException("made-up") },
        ).forEach { gone: () -> Nothing ->
            var opened = 0
            val places =
                object : BackupPlaces by folder {
                    override fun open(uri: String) = if (uri == wrong && ++opened == 2) gone() else folder.open(uri)
                }

            assertEquals(listOf("2027-01-01-0000", "2027-01-02-0000").map(::named), names(places))
        }
    }

    @Test
    fun noMoreThanFiftyFilesAreOpenedTheNewestByName() {
        repeat(60) { put(named("2027-01-01-%04d".format(it)), backup(NEW_YEAR + it)) }
        var opened = 0
        folder.step = { if (it == "before open") opened++ }

        val found = names()

        assertEquals(50, opened)
        assertEquals(50, found.size)
        assertEquals(named("2027-01-01-0059"), found.first())
        assertEquals(named("2027-01-01-0010"), found.last())
    }

    @Test
    fun itSaysWhenThePersonHasToPickTheFolder() {
        assertFalse(runBlocking { finder().find() }.needsFolder)

        folder.isThere = false

        assertTrue(runBlocking { finder().find() }.needsFolder)
    }

    @Test
    fun theOneOlderThanARefusedFileIsOffered() =
        runBlocking<Unit> {
            val old = put(named("2027-01-01-0000"), backup(NEW_YEAR))
            val new = put(named("2027-01-02-0000"), backup(NEW_YEAR + DAY).copyOf(200))

            assertEquals(named("2027-01-01-0000"), finder().olderThan(file(new))?.name)
            assertNull(finder().olderThan(file(old)))
        }

    // As one chosen through the system's picker, which gives another address.
    @Test
    fun forAFileThatIsNotInTheListItsOwnTimeCounts() =
        runBlocking<Unit> {
            put(named("2027-01-01-0000"), backup(NEW_YEAR))
            put(named("2027-01-03-0000"), backup(NEW_YEAR + 2 * DAY))
            val chosen = FakeFile("made-up", backup(NEW_YEAR + DAY))
            folder.files["made-up:chosen"] = chosen

            assertEquals(named("2027-01-01-0000"), finder().olderThan(file("made-up:chosen"))?.name)
            chosen.bytes = ByteArray(0)
            assertNull(finder().olderThan(file("made-up:chosen")))
            assertNull(finder().olderThan(file("made-up:nowhere")))
        }

    @Test
    fun nothingIsChangedAndNothingNamedInAText() {
        put(named("2027-01-01-0000"), backup(NEW_YEAR))
        val steps = mutableListOf<String>()
        folder.step = { steps += it.substringAfter(' ') }

        val found = runBlocking { finder().find() }.newestFirst.single()

        assertEquals(setOf("find", "open"), steps.toSet())
        assertFalse(found.toString().contains("2027"))
        assertFalse(found.toString().contains("made-up:"))
    }
}
