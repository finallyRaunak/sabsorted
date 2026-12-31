package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.code
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What receiving asks the poster of what is showing, and of what can be heard. */
class PosterAskedTest {
    private val rig = AlertRig()
    private val held = alert(1, key = AlertKey.Held("made-up"))

    @Test
    fun theHeldAlertsThatAreShowing() {
        rig.post(held, alert(2), code(3))

        assertEquals(listOf(AlertKey.Held("made-up")), rig.poster.heldShowing())
    }

    @Test
    fun noHeldAlertWhenTheListCannotBeAsked() {
        rig.post(held)
        rig.android.failsToList = true

        assertEquals(emptyList<AlertKey.Held>(), rig.poster.heldShowing())
    }

    @Test
    fun aCodeIsShowingAsOneAlsoAfterAProcessStart() {
        val code = code(1)
        val plain = alert(2)
        rig.post(code, plain)
        rig.restart()

        assertTrue(rig.poster.isShowingAsCode(code.key))
        assertFalse(rig.poster.isShowingAsCode(plain.key))
        assertFalse(rig.poster.isShowingAsCode(code(3).key))
    }

    // As listed: a code found since, and not yet on the screen, does not count.
    @Test
    fun oneNotYetShownAsACodeIsNotShowingAsOne() {
        rig.post(alert(1))
        rig.android.shedUpdates = 1

        rig.poster.post(code(1), rig.done(code(1).key))

        assertFalse(rig.poster.isShowingAsCode(code(1).key))
    }

    @Test
    fun nothingIsShowingAsACodeWhenTheListCannotBeAsked() {
        rig.post(code(1))
        rig.android.failsToList = true

        assertFalse(rig.poster.isShowingAsCode(code(1).key))
    }

    @Test
    fun aChannelThatIsOnWithASoundIsSounding() {
        rig.android.soundless.add("other")

        assertTrue(rig.poster.isSounding(AlertChannel.CODES))
        assertFalse(rig.poster.isSounding(AlertChannel.OTHER))
    }

    @Test
    fun noChannelSoundsWhenOffOrNotAllowedOrNotToBeAsked() {
        rig.android.off.add("codes")
        assertFalse(rig.poster.isSounding(AlertChannel.CODES))
        rig.android.off.clear()
        rig.android.off.add("permission")
        assertFalse(rig.poster.isSounding(AlertChannel.CODES))
        rig.android.off.clear()
        rig.android.failsToList = true
        assertFalse(rig.poster.isSounding(AlertChannel.CODES))
    }
}
