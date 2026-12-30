package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LIMIT = 5

/** The process ends after each change it makes to the phone in turn. */
class AlertDeathTest {
    private val alerts =
        listOf(alert(1, chat = "made-up"), alert(2), code(3), alert(4), code(5), alert(6, chat = "made-up"), code(7))

    private fun run(dieAt: Int): AlertRig {
        val rig = AlertRig(LIMIT)
        rig.life.dieAt = dieAt
        alerts.forEach { rig.post(it) }
        return rig
    }

    // Marked as seen means the person was told: by the alert, or by a listed summary that counts it.
    private fun check(
        rig: AlertRig,
        at: String,
    ) {
        val counted =
            rig.file
                .read()
                .counted
                .map { it.tag }
        val inSummary = rig.android.summaryCount ?: 0
        val untold = alerts.filter { rig.isSeen(it) && !rig.isShown(it) }
        assertTrue("$at: ${untold.map { it.key }} counted $counted", untold.all { it.key.tag in counted })
        assertTrue("$at: ${untold.size} untold, summary says $inSummary", untold.size <= inSummary)
    }

    @Test
    fun noMessageIsSeenWithoutHavingBeenTold() {
        val whole = run(Int.MAX_VALUE).life.effects
        assertTrue(whole > alerts.size * 2)

        for (dieAt in 0..whole) {
            val rig = run(dieAt)
            check(rig, "died after $dieAt")

            // The next start alerts what is not seen.
            rig.restart()
            alerts.filterNot(rig::isSeen).forEach(rig::missed)
            check(rig, "started again after $dieAt")
            assertTrue("after $dieAt", alerts.all(rig::isSeen))
        }
    }
}
