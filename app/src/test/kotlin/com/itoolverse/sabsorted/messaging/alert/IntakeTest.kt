package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import org.junit.Assert.assertEquals
import org.junit.Test

private const val LIMIT = 10
private const val TAG = "SMS:1:1"

class IntakeTest {
    private val rig = AlertRig(LIMIT)
    private val desk = Desk(rig.android, rig.marks, Board(LIMIT), rig.clock, LIMIT)

    // Kept, it would have a later post of the tag taken for one a cancel may have hit, and posted quietly.
    @Test
    fun aCancelThatNoPostIsComingAfterIsForgotten() {
        desk.crossed.add(TAG)

        Intake(desk, SummaryCount(desk, rig.file)).takeIn()

        assertEquals(emptySet<String>(), desk.crossed)
    }
}
