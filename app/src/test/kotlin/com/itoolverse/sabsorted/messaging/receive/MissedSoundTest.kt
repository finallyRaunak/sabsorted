package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.SUMMARY_TAG
import com.itoolverse.sabsorted.messaging.alert.isHeardByItself
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.messaging.fake.AlertRig
import com.itoolverse.sabsorted.messaging.fake.alert
import com.itoolverse.sabsorted.messaging.fake.rowKey
import com.itoolverse.sabsorted.messaging.hand.InHand
import com.itoolverse.sabsorted.parser.AlertChannel
import com.itoolverse.sabsorted.parser.CodeResult
import com.itoolverse.sabsorted.parser.MessageSorter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val OFFERS_SENDER = "AD-SHOPNM-P"
private const val BLOCKED = "+915550000009"
private val OTHERS = listOf("+915550000002", "+915550000003")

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

    private fun offers(count: Int) =
        (1..count).map {
            world.sms(body = "Big sale this weekend $it", at = NOW - 10_000 + it, sender = OFFERS_SENDER)
        }

    // Android keeps the offers channel quiet, so only the summary's own noise tells here.
    private val summarySounds get() = rig.android.sounds.filter { it == SUMMARY_TAG }

    @Test
    fun offersMakeNoSoundOnEitherSideOfTheLimit() =
        listOf(5, 6).forEach { count ->
            val test = MissedSoundTest()
            test.offers(count)

            test.missed()

            val channels =
                test.rig.android.posts
                    .filterIsInstance<Posting.Message>()
                    .map { it.alert.channel }
            assertEquals("$count", if (count == 5) List(5) { AlertChannel.OFFERS } else emptyList(), channels)
            assertEquals("$count", emptyList<String>(), test.summarySounds)
        }

    @Test
    fun offersWithOneOrdinaryMessageMakeOneSound() {
        offers(6)
        messages(1)

        missed()

        assertEquals(7, rig.android.summaryCount)
        assertEquals(listOf(SUMMARY_TAG), summarySounds)
    }

    // Whether the person has made the channel louder is not asked: that is between them and Android.
    @Test
    fun offersGivenUpIntoTheSummaryMakeNoSound() {
        rig.android.drops = { it != SUMMARY_TAG }

        rig.post(alert(1, channel = AlertChannel.OFFERS))

        assertEquals(1, rig.android.summaryCount)
        assertEquals(emptyList<String>(), summarySounds)
    }

    @Test
    fun anOrdinaryOneGivenUpIntoTheSummarySounds() {
        rig.android.drops = { it != SUMMARY_TAG }

        rig.post(alert(1))

        assertEquals(listOf(SUMMARY_TAG), summarySounds)
    }

    @Test
    fun offersThatGiveWayUnheardMakeNoSummarySound() {
        val small = AlertRig(limit = 5)
        small.android.delay = { if (it == SUMMARY_TAG) 0 else 60_000 }

        // The newest first, so that Android drops the oldest, which are the ones to give way.
        small.queue((8L downTo 1L).map { alert(it, received = it, channel = AlertChannel.OFFERS) })
        small.executor.runAll()

        val summaries = small.android.posts.filterIsInstance<Posting.Summary>()
        assertTrue(summaries.isNotEmpty())
        assertFalse(summaries.any { it.sound })
    }

    @Test
    fun aCodeIsHeardWhateverItsChannel() {
        val codes = MessageSorter().quickCheck(SENDER, OTP, Instant.ofEpochMilli(NOW), ZoneOffset.UTC, false).codes

        assertTrue(offer(codes).isHeardByItself)
        assertFalse(offer(null).isHeardByItself)
    }

    private fun offer(codes: CodeResult?) =
        NewAlert(
            key = rowKey(1),
            chatKey = null,
            sender = OFFERS_SENDER,
            body = OTP,
            codes = codes,
            channel = AlertChannel.OFFERS,
            way = AlertWay.SOUND,
            listDateMs = 1,
            receivedElapsedMs = null,
            subId = 1,
            content = AlertContent.TEXT,
        )

    private fun pictures(
        count: Int,
        from: String = SENDER,
    ): List<MessageRef> =
        (1..count).map {
            val at = (NOW / 1_000 - 30 + world.stored.size) * 1_000
            val ref = world.mms(at, from)
            val parties = listOf(Party(PartyRole.FROM, from)) + OTHERS.map { Party(PartyRole.TO, it) }
            world.stored += storedMms(id = ref.id, parties = parties, dateMs = at)
            ref
        }

    private fun muteTheGroup() {
        val probe = MissedSoundTest()
        probe.pictures(1)
        probe.world.missed()
        val group =
            probe.world.alerts.posted
                .single()
                .chatKey!!
        assertTrue(isGroupChat(group))
        world.state.state = AlertState(mutedGroups = setOf(group))
    }

    @Test
    fun picturesOfAMutedGroupMakeNoSoundOnEitherSideOfTheLimit() =
        listOf(5, 6).forEach { count ->
            val test = MissedSoundTest()
            test.muteTheGroup()
            test.pictures(count)

            test.missed()

            assertEquals("$count", emptyList<String>(), test.rig.android.sounds)
        }

    @Test
    fun whereThePeopleCannotBeReadTheyAreCountedAndSound() {
        muteTheGroup()
        pictures(6)
        world.whileReading = { error("made-up failure") }

        missed()

        assertEquals(6, rig.android.summaryCount)
        assertEquals(listOf(SUMMARY_TAG), summarySounds)
    }

    // The quick check never sees the text of a picture message: only its row says that it is a code.
    private fun sortedAsCode(ref: MessageRef) {
        world.marks[ref to world.stored.single { it.ref == ref }.dateMs] = SortedAs(isCode = true)
    }

    private val ownAlerts get() = rig.android.posts.filterIsInstance<Posting.Message>()

    @Test
    fun aPictureThatIsACodeGetsItsOwnAlertAndSounds() =
        listOf(1, 7).forEach { count ->
            val test = MissedSoundTest()
            test.muteTheGroup()
            val code = test.pictures(count).last()
            test.sortedAsCode(code)

            test.missed()

            val tag =
                test.rowKeyOf(
                    code,
                    test.world.stored
                        .last()
                        .dateMs,
                )
            val alert = test.ownAlerts.single { it.tag == tag }
            assertEquals("$count", AlertWay.SOUND to AlertChannel.CODES, alert.alert.way to alert.alert.channel)
            assertEquals("$count", listOf(alert.tag), test.rig.android.sounds)
            assertEquals("$count", if (count == 7) 6 else null, test.rig.android.summaryCount)
        }

    @Test
    fun aCodeOfABlockedSenderStaysHeldBack() {
        val code = pictures(1, from = BLOCKED).single()
        sortedAsCode(code)
        val key = AlertState().senderKeyOf(BLOCKED, null, world.numberFormatter())!!
        world.state.state = AlertState(blocked = setOf(key))

        missed()

        assertEquals(emptyList<Posting.Message>(), ownAlerts)
    }

    @Test
    fun aSenderBlockedDuringTheReadIsNotCounted() {
        pictures(6)
        pictures(1, from = BLOCKED)
        val key = AlertState().senderKeyOf(BLOCKED, null, world.numberFormatter())!!
        world.whileReading = { world.state.state = AlertState(blocked = setOf(key)) }

        missed()

        assertEquals(6, rig.android.summaryCount)
    }

    @Test
    fun aPictureOfABlockedSenderIsNotCounted() {
        muteTheGroup()
        pictures(6)
        val blocked = pictures(1, from = BLOCKED).single()
        val key = AlertState().senderKeyOf(BLOCKED, null, world.numberFormatter())!!
        world.state.state = world.state.state!!.copy(blocked = setOf(key))

        missed()

        assertEquals(6, rig.android.summaryCount)
        assertEquals(emptyList<String>(), rig.android.sounds)
        assertFalse(world.inHand.holds(blocked))
    }

    @Test
    fun aReadThatDoesNotComeBackHoldsUpNoCodeAndLosesNothing() {
        muteTheGroup()
        pictures(6)
        world.sms(body = OTP, at = NOW - 500)
        world.readWaitMs = 50
        val release = CountDownLatch(1)
        var postedAtTheRead = emptyList<String>()
        world.whileReading = {
            postedAtTheRead = rig.android.posts.map { it.tag }
            release.await(10, TimeUnit.SECONDS)
        }

        missed()
        release.countDown()

        assertEquals(1, postedAtTheRead.size)
        assertEquals(6, rig.android.summaryCount)
        assertEquals(listOf(SUMMARY_TAG), summarySounds)
    }

    // The count never gets anywhere, as when the process ends after the read: nothing is noted as alerted.
    @Test
    fun anEndBetweenTheReadAndTheCountLeavesAllOwed() {
        pictures(6)
        world.poster =
            object : MessageAlerts by world.alerts {
                override fun count(
                    keys: List<Pair<AlertKey, Long>>,
                    silent: Set<AlertKey>,
                    done: (AlertEnd) -> Unit,
                ) = Unit
            }
        world.missed()
        world.inHand = InHand()
        world.poster = null

        world.missed()

        assertEquals(6, world.alerts.counted.size)
    }

    @Test
    fun aCheckCancelledAtTheReadLetsAllGo() {
        val all = pictures(6) + messages(1)
        world.whileReading = { throw CancellationException("made-up end") }

        assertThrows(CancellationException::class.java) { missed() }

        assertEquals(emptyList<MessageRef>(), all.filter(world.inHand::holds))
    }

    @Test
    fun aCheckCancelledAtTheLookUpOfRowsLetsAllGo() {
        val all = messages(2) + pictures(2)
        world.whileSorting = { throw CancellationException("made-up end") }

        assertThrows(CancellationException::class.java) { missed() }

        assertEquals(emptyList<MessageRef>(), all.filter(world.inHand::holds))
    }

    private fun rowKeyOf(
        ref: MessageRef,
        date: Long,
    ) = AlertKey.Row(ref, date).tag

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
