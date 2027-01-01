package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MOST_STEPS = 200

/** The process ends at every step of receiving and of a start, then the next start: nothing is silent. */
class AlertDeathTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val sorter = MessageSorter()

    private fun life(name: String) = AlertLife(CheckWorld(sorter), folder.newFolder(name))

    /** Runs [once] with the process ending at step 0, 1, 2 and on, until it gets through without ending. */
    private fun everyStep(once: (Int) -> AlertLife) {
        val isThrough = (0..MOST_STEPS).any { once(it).deaths == 0 }
        assertTrue("more steps than were tried", isThrough)
    }

    // Sounds of each body, over every tag it was alerted under.
    private fun CheckWorld.sounds(body: String): Int {
        val tags =
            alerts.posted
                .filter { it.body == body }
                .map { it.key.tag }
                .toSet()
        return alerts.sounds.count { it in tags }
    }

    private fun check(
        life: AlertLife,
        step: Int,
        bodies: List<String>,
    ) {
        life.restart()
        life.start()
        life.start()
        bodies.forEach {
            val sounds = life.world.sounds(it)
            assertTrue("step $step: silent", sounds >= 1)
            assertTrue("step $step: $sounds sounds", sounds <= 1 + life.deaths)
        }
    }

    @Test
    fun atEveryStepOfReceivingASavedMessage() {
        everyStep { step ->
            val life = life("saved$step")
            life.start()
            life.stepsLeft = step

            life.deliver(OTP)

            // Ended before the save, the delivery is lost here: the second announcement is for that.
            val saved =
                life.world.highestSms() > 0 ||
                    life.world.held
                        .list()
                        .isNotEmpty()
            check(life, step, listOfNotNull(OTP.takeIf { saved }))
            life
        }
    }

    @Test
    fun atEveryStepOfReceivingAHeldMessage() {
        everyStep { step ->
            val life = life("held$step")
            life.start()
            life.world.store.refuses = true
            life.stepsLeft = step

            life.deliver(OTP)

            val saved =
                life.world.held
                    .list()
                    .isNotEmpty()
            life.world.store.refuses = step % 2 == 0
            check(life, step, listOfNotNull(OTP.takeIf { saved }))
            life
        }
    }

    @Test
    fun atEveryStepOfAStartThatOwesAlerts() {
        val bodies = listOf(OTP, "made up one", "made up two")
        everyStep { step ->
            val life = life("start$step")
            life.start()
            life.restart()
            life.world.floor.value = NOW - HOUR_MS
            bodies.take(2).forEach { life.world.sms(body = it) }
            life.world.heldSms(body = bodies[2])
            life.world.store.refuses = step % 2 == 0
            life.stepsLeft = step

            life.start()

            life.world.store.refuses = false
            check(life, step, bodies)
            life
        }
    }

    @Test
    fun atEveryStepOfACodeFoundLate() {
        val body = "made up LATE 1"
        everyStep { step ->
            val life = life("late$step")
            life.muteSender()
            life.start()
            life.stepsLeft = step

            life.deliver(body)

            val saved =
                life.world.highestSms() > 0 ||
                    life.world.held
                        .list()
                        .isNotEmpty()
            check(life, step, listOfNotNull(body.takeIf { saved }))
            life
        }
    }

    @Test
    fun oneDeliveryInTwoRowsRingsOnceAlsoAfterARestart() {
        val life = life("copies")
        life.start()
        life.restart()
        life.world.floor.value = NOW - HOUR_MS
        repeat(2) { life.world.sms(body = OTP) }

        life.start()
        life.restart()
        life.dismiss()
        life.start()

        assertEquals(1, life.world.sounds(OTP))
    }

    @Test
    fun aDownloadedPictureMessageIsNotAlertedAsWaiting() {
        val life = life("picture")
        life.start()
        life.restart()
        life.world.floor.value = NOW - HOUR_MS
        val ref = life.world.mms(NOW - 1_000)

        life.start()

        val alert =
            life.world.alerts.posted
                .single { (it.key as AlertKey.Row).ref == ref }
        assertEquals(AlertContent.TEXT, alert.content)
    }

    @Test
    fun aStartForAMessageAlertsItAndWhatWasOwedOnce() {
        val life = life("message")
        life.start()
        life.restart()
        life.world.floor.value = NOW - HOUR_MS
        life.world.sms(body = "owed")

        life.deliver(OTP)
        life.start()

        assertEquals(1, life.world.sounds("owed"))
        assertEquals(1, life.world.sounds(OTP))
    }
}
