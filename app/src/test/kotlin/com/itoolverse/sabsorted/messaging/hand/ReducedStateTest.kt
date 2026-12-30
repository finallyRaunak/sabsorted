package com.itoolverse.sabsorted.messaging.hand

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReducedStateTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val record by lazy { EndRecordFile(folder.root) }
    private var now = START_MS
    private var boot = BOOT
    private var elapsed = START_MS

    private fun add(
        atMs: Long,
        elapsedMs: Long = atMs,
        step: String = "",
        bootCount: Int = BOOT,
    ) = record.add(End(atMs, elapsedMs, "java.lang.Error", step, VERSION, bootCount))

    private fun start(version: Long = VERSION) = ReducedState(record, { now }, version, { boot }, { elapsed })

    private fun twoEnds(apartMs: Long = MINUTE_MS) {
        add(START_MS - apartMs)
        add(START_MS)
    }

    @Test
    fun noEndsMeanTheUsualState() {
        assertFalse(start().isOn)
        assertFalse(start().takeNotice())
    }

    @Test
    fun oneEndIsNotEnough() {
        add(START_MS)

        assertFalse(start().isOn)
    }

    @Test
    fun twoEndsInFiveMinutesStartTheReducedState() {
        twoEnds(apartMs = 5 * MINUTE_MS)

        assertTrue(start().isOn)
    }

    @Test
    fun endsSixMinutesApartDoNot() {
        twoEnds(apartMs = 6 * MINUTE_MS)

        assertFalse(start().isOn)
    }

    @Test
    fun aClockThatMovedIsOutweighedByTimeSinceBoot() {
        add(START_MS - DAY_MS / 2, elapsedMs = 60_000)
        add(START_MS, elapsedMs = 120_000)
        elapsed = 130_000

        assertTrue(start().isOn)
    }

    @Test
    fun timeSinceBootThatBeganAgainLeavesTheClockToSay() {
        add(START_MS - MINUTE_MS, elapsedMs = 900_000, bootCount = BOOT - 1)
        add(START_MS, elapsedMs = 30_000)
        elapsed = 40_000

        assertTrue(start().isOn)
    }

    @Test
    fun endsDaysApartEachSoonAfterItsOwnBootDoNot() {
        add(START_MS - 3 * DAY_MS, elapsedMs = 30_000, bootCount = BOOT - 1)
        add(START_MS, elapsedMs = 60_000)

        assertFalse(start().isOn)
    }

    @Test
    fun aDayOfRunningEndsItWhateverTheClockSays() {
        twoEnds()
        now = START_MS - 60 * MINUTE_MS

        elapsed = START_MS + DAY_MS - 1
        assertTrue(start().isOn)
        elapsed = START_MS + DAY_MS
        assertFalse(start().isOn)
    }

    @Test
    fun aDayOfRunningSinceALaterBootEndsItToo() {
        twoEnds()
        boot = BOOT + 1

        elapsed = DAY_MS - 1
        assertTrue(start().isOn)
        elapsed = DAY_MS
        assertFalse(start().isOn)
    }

    @Test
    fun aStepThatFailedADayApartIsKept() {
        add(START_MS - DAY_MS - MINUTE_MS, elapsedMs = 0, step = "pictures", bootCount = BOOT - 1)
        add(START_MS - MINUTE_MS)
        add(START_MS, step = "pictures")

        val state = start()

        assertTrue(state.isOn)
        assertFalse(state.leavesOut("pictures"))
    }

    @Test
    fun aStepThatFailedTwiceWithinADayIsLeftOutThoughNotInTheSamePair() {
        add(START_MS - DAY_MS / 2, step = "pictures")
        add(START_MS - MINUTE_MS)
        add(START_MS, step = "pictures")

        assertTrue(start().leavesOut("pictures"))
    }

    @Test
    fun itEndsWithTryAgainAnUpdateOrADay() {
        twoEnds()
        now = START_MS + DAY_MS - 1
        assertTrue(start().isOn)

        now = START_MS + DAY_MS
        assertFalse(start().isOn)

        now = START_MS
        assertFalse(start(version = VERSION + 1).isOn)

        val state = start()
        state.tryAgain()
        assertFalse(state.isOn)
        assertFalse(start().isOn)
    }

    @Test
    fun aClockSetBackALittleKeepsItAndALongWayEndsIt() {
        twoEnds()

        now = START_MS - 60 * MINUTE_MS
        assertTrue(start().isOn)
        now = START_MS - 2 * DAY_MS
        assertFalse(start().isOn)
    }

    @Test
    fun aStepThatEndedTheProcessTwiceIsLeftOut() {
        add(START_MS - MINUTE_MS, step = "pictures")
        add(START_MS, step = "pictures")

        val state = start()

        assertTrue(state.leavesOut("pictures"))
        assertFalse(state.leavesOut("sending"))
    }

    @Test
    fun aStepThatEndedTheProcessOnceIsKept() {
        add(START_MS - MINUTE_MS, step = "pictures")
        add(START_MS, step = "sending")

        assertFalse(start().leavesOut("pictures"))
    }

    @Test
    fun nothingIsLeftOutInTheUsualState() {
        add(START_MS - 60 * MINUTE_MS, step = "pictures")
        add(START_MS, step = "pictures")

        assertFalse(start().leavesOut("pictures"))
    }

    @Test
    fun receivingIsNeverLeftOut() {
        add(START_MS - MINUTE_MS, step = Step.RECEIVING)
        add(START_MS, step = Step.RECEIVING)

        val state = start()

        assertTrue(state.isOn)
        assertFalse(state.leavesOut(Step.RECEIVING))
    }

    @Test
    fun theNoticeIsGivenOncePerEnd() {
        add(START_MS)

        assertTrue(start().takeNotice())
        assertFalse(start().takeNotice())

        add(START_MS + 1)
        val state = start()
        assertTrue(state.takeNotice())
        assertFalse(state.takeNotice())
    }

    @Test
    fun aDamagedRecordFileMeansTheUsualState() {
        twoEnds()
        val file = folder.root.listFiles()!!.single()
        file.writeText("half a li\n" + file.readText())

        val state = start()

        assertFalse(state.isOn)
        assertFalse(state.takeNotice())
        assertEquals(emptyList<End>(), record.ends())
    }

    private companion object {
        const val VERSION = 3L
        const val BOOT = 9
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE_MS
        const val START_MS = 100 * DAY_MS
    }
}
