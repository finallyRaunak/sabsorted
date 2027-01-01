package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.zip.CRC32

private val FULL =
    AlertState(
        blocked = setOf("BUSINESS_HEADER:MADEUP", "PHONE_NUMBER:+910000000001"),
        muted = setOf("SHORT_CODE:56161"),
        trusted = setOf("PHONE_NUMBER:+910000000002"),
        spam = setOf("EMAIL:made-up@example.com"),
        mutedGroups = setOf("PHONE_NUMBER:+910000000003\nPHONE_NUMBER:+910000000004"),
        simCountries = mapOf(1 to "IN", 7 to "GB"),
        privacy = AlertPrivacy(false, false, true, true, false),
        anyAbroad = false,
    )

class StoredAlertStateFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val path: File get() = folder.root.resolve("alert_state")

    private fun stored(files: SafeFiles = SafeFiles()) = StoredAlertStateFile(path, files)

    private fun write(state: AlertState) = assertTrue(stored().update { state })

    @Test
    fun whatIsWrittenIsReadBack() {
        write(FULL)
        assertEquals(FULL, stored().read())

        write(AlertState())
        assertEquals(AlertState(), stored().read())
    }

    @Test
    fun aMissingFileIsNoState() {
        assertNull(stored().read())
    }

    @Test
    fun aCutFileIsNoState() {
        write(FULL)
        val whole = path.readBytes()

        for (length in 0 until whole.size) {
            path.writeBytes(whole.copyOf(length))
            assertNull("cut at $length", stored().read())
        }
    }

    @Test
    fun aChangedByteIsNoState() {
        write(FULL)
        val whole = path.readBytes()

        for (place in whole.indices) {
            val changed = whole.copyOf().also { it[place] = (it[place].toInt() xor 1).toByte() }
            path.writeBytes(changed)
            assertNull("changed at $place", stored().read())
        }
    }

    @Test
    fun aNewerVersionIsNoState() {
        write(FULL)
        val (_, _, payload) = path.readText().split('\n')
        val sum = CRC32().apply { update("3\n$payload".toByteArray()) }.value

        path.writeText("3\n$sum\n$payload")

        assertNull(stored().read())
    }

    @Test
    fun aFolderInItsPlaceIsNoState() {
        assertTrue(path.mkdirs())

        assertNull(stored().read())
    }

    @Test
    fun aFileThatIsThereAndCannotBeReadIsNotTakenForAMissingOne() {
        assertTrue(path.mkdirs())

        assertFalse(stored().update { null })
    }

    @Test
    fun theChangeGetsTheStateNowAndNullLeavesTheFile() {
        val seen = mutableListOf<AlertState?>()

        assertTrue(
            stored().update {
                seen += it
                null
            },
        )
        assertFalse(path.exists())

        write(FULL)
        val before = path.readBytes()
        assertTrue(
            stored().update {
                seen += it
                null
            },
        )

        assertEquals(listOf(null, FULL), seen)
        assertTrue(before.contentEquals(path.readBytes()))
    }

    @Test
    fun aDeathOnTheWayLeavesTheOldStateWhole() {
        write(FULL)
        val dying =
            listOf(
                object : SafeFiles() {
                    override fun write(
                        file: File,
                        text: String,
                    ) {
                        file.writeText(text.take(text.length / 2))
                        throw IOException("made-up death")
                    }
                },
                object : SafeFiles() {
                    override fun rename(
                        from: File,
                        to: File,
                    ): Unit = throw IOException("made-up death")
                },
            )

        for (files in dying) {
            assertFalse(stored(files).update { AlertState() })
            assertEquals(FULL, stored().read())
        }
    }

    @Test
    fun aChangeThatThrowsIsNoErrorForTheCaller() {
        write(FULL)

        assertFalse(stored().update { error("made-up") })

        assertEquals(FULL, stored().read())
    }

    @Test
    fun theFileCanBeTakenAway() {
        write(FULL)

        assertTrue(stored().delete())
        assertNull(stored().read())
        assertTrue("twice", stored().delete())
    }

    @Test
    fun theStateDoesNotPrintWhatItHolds() {
        assertEquals("AlertState(content hidden)", FULL.toString())
    }

    @Test
    fun theFileHoldsWhatItSaysAndNoMore() {
        write(AlertState(blocked = setOf("BUSINESS_HEADER:MADEUP")))
        val (version, _, payload) = path.readText().split('\n')

        assertEquals("2", version)
        assertTrue(String(Base64.getDecoder().decode(payload)).contains("MADEUP"))
    }
}
