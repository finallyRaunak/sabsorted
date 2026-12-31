package com.itoolverse.sabsorted.messaging.receive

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

private const val DAY = 24 * 60 * 60 * 1_000L

class FileAlertFloorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val path by lazy { File(folder.root, "floor") }

    private fun floor() = FileAlertFloor(path, clock = { NOW })

    // The role was never held before: nothing older can be a message this app saved, so no old one rings.
    @Test
    fun theFirstFloorOfAllIsTheArrivalOfThatMessageCutToTheSecond() {
        assertNull(floor().now())

        floor().lowerTo(NOW + 700)

        assertEquals(NOW, floor().now())
    }

    @Test
    fun aFloorThatWasThereAndIsLostStartsAtTheWindow() {
        floor().startAt(NOW)
        path.delete()

        floor().lowerTo(NOW)

        assertEquals(NOW - DAY, floor().now())
    }

    @Test
    fun aFloorFirstWrittenByAMessageCountsAsThereWhenLost() {
        floor().lowerTo(NOW)
        path.delete()

        floor().lowerTo(NOW)

        assertEquals(NOW - DAY, floor().now())
    }

    @Test
    fun itIsLoweredAndNeverRaised() {
        floor().startAt(NOW)
        floor().lowerTo(NOW - 2 * DAY)
        floor().lowerTo(NOW)

        assertEquals(NOW - 2 * DAY, floor().now())
    }

    @Test
    fun oneThatCannotBeReadIsWrittenAnew() {
        path.writeText("not a number")

        floor().lowerTo(NOW)

        assertEquals(NOW - DAY, floor().now())
    }

    @Test
    fun theFirstFloorIsWrittenOnlyWhereThereIsNone() {
        floor().startAt(NOW)
        floor().startAt(NOW - DAY)

        assertEquals(NOW, floor().now())
    }

    @Test
    fun aFloorThatCannotBeReadIsNotTakenForNone() {
        path.writeText("not a number")

        floor().startAt(NOW)

        assertNull(floor().now())
    }

    @Test
    fun aMarkThatCannotBeWrittenDoesNotStopTheFloor() {
        val refusing =
            object : SafeFiles() {
                override fun write(
                    file: File,
                    text: String,
                ) {
                    if (".held" in file.name) throw IOException("full")
                    super.write(file, text)
                }
            }

        FileAlertFloor(path, clock = { NOW }, files = refusing).lowerTo(NOW)

        assertEquals(NOW, floor().now())
    }

    @Test
    fun whatWasNotCheckedIsKnownToALaterProcess() {
        floor().noteUnchecked(NOW)
        floor().noteUnchecked(NOW + 1)

        assertTrue(floor().isUnchecked(NOW))
        assertTrue(floor().isUnchecked(NOW + 1))
        assertFalse(floor().isUnchecked(NOW + 2))
        assertNull(floor().now())
    }

    @Test
    fun onlyTheLatestUncheckedOnesAreKept() {
        repeat(101) { floor().noteUnchecked(NOW + it) }

        assertFalse(floor().isUnchecked(NOW))
        assertTrue(floor().isUnchecked(NOW + 1))
        assertTrue(floor().isUnchecked(NOW + 100))
    }
}
