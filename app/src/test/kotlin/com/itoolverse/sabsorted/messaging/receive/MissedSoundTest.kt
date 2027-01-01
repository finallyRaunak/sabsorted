package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.rowKey
import org.junit.Assert.assertEquals
import org.junit.Test

/** The one summary of many missed messages sounds only where one of them would have sounded by itself. */
class MissedSoundTest {
    private val world = CheckWorld()
    private val rig = AlertRig()

    private fun messages(
        count: Int,
        sender: String = SENDER,
    ): List<MessageRef> =
        (1..count).map { world.sms(body = "hello $sender $it", at = NOW - 10_000 + it, sender = sender) }

    private fun missed() {
        world.poster = rig.poster
        world.missed()
        rig.executor.runAll()
    }

    private fun mute(sender: String) {
        val key = AlertState().senderKeyOf(sender, null, world.numberFormatter())!!
        world.state.state = AlertState(muted = setOf(key))
    }

    @Test
    fun spamMakesNoSoundOnEitherSideOfTheLimit() =
        listOf(5, 6).forEach { count ->
            val test = MissedSoundTest()
            test.world.spam.addAll(test.messages(count))

            test.missed()

            assertEquals("$count", emptyList<String>(), test.rig.android.sounds)
        }

    @Test
    fun sixFromAMutedSenderMakeNoSound() {
        mute(SENDER)
        messages(6)

        missed()

        assertEquals(6, rig.android.summaryCount)
        assertEquals(emptyList<String>(), rig.android.sounds)
    }

    @Test
    fun oneThatMaySoundAmongSilentOnesMakesOneSound() {
        world.spam.addAll(messages(6))
        messages(1, sender = "+915550000009")

        missed()

        assertEquals(7, rig.android.summaryCount)
        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    @Test
    fun sixOrdinaryOnesMakeOneSound() {
        messages(6)

        missed()

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    @Test
    fun whereItIsNotKnownWhatIsSpamTheSummarySounds() {
        world.spam.addAll(messages(6))
        world.isSpamUnknown = true

        missed()

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    // The process ends with the count on disk and no summary shown. The next one posts it from the file alone.
    private fun countedThenRestarted() {
        rig.life.dieAt = 1
        missed()
        rig.restart()
        rig.poster.count(emptyList()) {}
        rig.executor.runAll()
    }

    @Test
    fun afterARestartASummaryOfSilentOnesStaysSilent() {
        world.spam.addAll(messages(6))

        countedThenRestarted()

        assertEquals(6, rig.android.summaryCount)
        assertEquals(emptyList<String>(), rig.android.sounds)
    }

    // Counted twice before the worker has looked, as by two checks that judged it differently.
    private fun countedTwice(
        first: Boolean,
        second: Boolean,
    ) {
        val key = rowKey(1)
        listOf(first, second).forEach { isSilent ->
            rig.poster.count(listOf(key to 1L), if (isSilent) setOf(key) else emptySet()) {}
        }
        rig.executor.runAll()
    }

    @Test
    fun oneCountedSilentAndThenLoudSounds() {
        countedTwice(first = true, second = false)

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    @Test
    fun oneCountedLoudAndThenSilentStillSounds() {
        countedTwice(first = false, second = true)

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    @Test
    fun oneStillToSoundStaysSoWhenCountedSilentAfterARestart() {
        messages(6)
        rig.life.dieAt = 1
        missed()
        rig.restart()
        mute(SENDER)

        missed()

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }

    @Test
    fun afterARestartASummaryThatWasToSoundStillDoes() {
        messages(6)

        countedThenRestarted()

        assertEquals(listOf(SUMMARY_TAG), rig.android.sounds)
    }
}
