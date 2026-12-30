package com.itoolverse.sabsorted.messaging.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private const val DAY = 24 * 60 * 60 * 1_000L

class FileAlertFloorTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val path by lazy { File(folder.root, "floor") }

    private fun floor() = FileAlertFloor(path, clock = { NOW })

    @Test
    fun aMissingFloorStartsAtTheWindowAndNeverAtTheMessage() {
        assertNull(floor().now())

        floor().lowerTo(NOW)

        assertEquals(NOW - DAY, floor().now())
    }

    @Test
    fun itIsLoweredAndNeverRaised() {
        floor().lowerTo(NOW)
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
}
