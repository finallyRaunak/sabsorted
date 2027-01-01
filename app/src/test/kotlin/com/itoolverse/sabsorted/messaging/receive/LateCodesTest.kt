package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.alert.senderKeyOf
import com.itoolverse.sabsorted.parser.AlertChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

private const val AT = NOW - 1_000

/** A code the quick check does not find: its first alert was off the codes channel. */
private const val LATE = "made up LATE 100001"

private class FakeCodeRows : CodeRows {
    val refs = mutableListOf<MessageRef>()
    val alerted = mutableListOf<MessageRef>()

    override suspend fun unalerted(
        sinceMs: Long,
        aboveSms: Long,
        aboveMms: Long,
    ) = (refs - alerted.toSet()).map { CodeRow(it, dates.getValue(it)) }

    val dates = mutableMapOf<MessageRef, Long>()

    override suspend fun setAlerted(
        ref: MessageRef,
        dateMs: Long,
    ) {
        alerted.add(ref)
    }
}

class LateCodesTest {
    private val world = CheckWorld()
    private val rows = FakeCodeRows()
    private var memory = AlertMemory()
    private val holdMemory = HoldMemory()
    private val messages = mutableMapOf<MessageRef, StoredMessage>()
    private val again = mutableListOf<MessageRef>()

    @Suppress("LongParameterList") // The columns a test sets.
    private fun code(
        at: Long = AT,
        creator: String? = OWN_PACKAGE,
        isRead: Boolean = false,
        box: MessageBox = MessageBox.INBOX,
        body: String = LATE,
        seen: Int = 1,
    ): MessageRef {
        val ref = world.sms(body = body, at = at, sentAt = at - 500, creator = creator, seen = seen)
        val sample =
            storedSms(
                id = ref.id,
                body = body,
                address = SENDER,
                dateMs = at,
                dateSentMs = at - 500,
                box = box,
                isRead = isRead,
            )
        messages[ref] = sample
        rows.refs.add(ref)
        rows.dates[ref] = at
        return ref
    }

    private fun run(refs: List<MessageRef>? = null) =
        runBlocking {
            LateCodes(
                world,
                world.inHand,
                world.phone,
                rows,
                { asked -> asked.mapNotNull { messages[it] } },
                memory,
                holdMemory = holdMemory,
                unsavedWaitMs = 0,
                again = { again.addAll(it) },
            ).run(refs)
        }

    private fun key(
        ref: MessageRef,
        at: Long = AT,
    ) = AlertKey.Row(ref, at)

    // The row of a picture message can say it is a code before any alert: that alert is the one that sounds.
    @Test
    fun aMissedPictureSortedAsACodeIsNotHeardAgainByTheLateLook() {
        val ref = world.mms(AT)
        val date = AT / 1_000 * 1_000
        val parties = listOf("+915550000002", "+915550000003").map { Party(PartyRole.TO, it) }
        val from = Party(PartyRole.FROM, SENDER)
        messages[ref] =
            storedMms(id = ref.id, parties = parties + from, dateMs = date, parts = listOf(textPart(0, OTP)))
        world.stored += messages.getValue(ref)
        rows.refs.add(ref)
        rows.dates[ref] = date
        world.marks[ref to date] = SortedAs(isCode = true)
        val muted = AlertState().senderKeyOf(SENDER, null, world.numberFormatter())!!
        world.state.state = AlertState(muted = setOf(muted))
        world.poster = RecordedAlerts(world.alerts, memory) {}

        world.missed()
        run()

        assertEquals(listOf(key(ref, date).tag), world.alerts.sounds)
        assertEquals(1, world.alerts.posted.size)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun aLateCodeInAGroupMessageAlertsUnderTheKeyOfTheWholeChat() {
        val ref = world.mms(AT)
        val date = AT / 1_000 * 1_000
        val parties =
            listOf(
                Party(PartyRole.FROM, "+915550000001"),
                Party(PartyRole.TO, "+915550000002"),
                Party(PartyRole.TO, "+915550000003"),
            )
        messages[ref] = storedMms(id = ref.id, parties = parties, dateMs = date, parts = listOf(textPart(0, OTP)))
        rows.refs.add(ref)
        rows.dates[ref] = date

        run()

        assertEquals(
            true,
            isGroupChat(
                world.alerts.posted
                    .single()
                    .chatKey
                    .orEmpty(),
            ),
        )
    }

    // The poster holds back only a code that was swiped here. Left open, the next process would ring it.
    @Test
    fun aSwipedCodeIsNotedAsDoneAndDoesNotRingAfterARestart() {
        val ref = code(body = OTP)
        memory.note(key(ref), Heard.SILENT)
        world.alerts.end = AlertEnd.HELD_BACK

        run()

        assertEquals(listOf(ref), rows.alerted)
        world.alerts.end = AlertEnd.SHOWING
        memory = AlertMemory()
        run()
        assertEquals(1, world.alerts.posted.size)
    }

    @Test
    fun aCodeWhoseFirstAlertMadeNoSoundSoundsOnceOnTheCodesChannel() {
        val ref = code(body = OTP)
        world.alerts.listed.add(key(ref).tag)
        memory.note(key(ref), Heard.SILENT)

        run()
        run()

        val alert = world.alerts.posted.single()
        assertEquals(AlertChannel.CODES to AlertWay.SOUND, alert.channel to alert.way)
        assertEquals(
            "123456",
            alert.codes
                ?.codes
                ?.single()
                ?.value,
        )
        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun anAlertThatShowsAsACodeIsNotedAndAnyOtherSounds() {
        val asCode = code()
        val silent = code(at = AT - 10)
        world.alerts.post(shownAs(asCode, AT, AlertChannel.CODES, AlertWay.SILENT)) {}
        world.alerts.post(shownAs(silent, AT - 10, AlertChannel.OTHER, AlertWay.SILENT)) {}
        world.alerts.posted.clear()

        run()

        assertEquals(listOf(key(silent, AT - 10).tag), world.alerts.sounds)
        assertEquals(setOf(asCode, silent), rows.alerted.toSet())
    }

    private fun shownAs(
        ref: MessageRef,
        at: Long,
        channel: AlertChannel,
        way: AlertWay,
    ) = NewAlert(key(ref, at), null, SENDER, OTP, null, channel, way, at, null, 1, AlertContent.TEXT)

    // The normal way of a late code: its alert sounded, and only then was the code found. Written, or a later
    // process would sound it again.
    @Test
    fun oneThatSoundedIsNotAlertedAgainAndIsNoted() {
        val ref = code()
        memory.note(key(ref), Heard.SOUNDED)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun oneThatWasHeldBackIsNotAlerted() {
        memory.note(key(code()), Heard.HELD_BACK)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(emptyList<MessageRef>(), rows.alerted)
    }

    @Test
    fun aCodeHeldAndNeverAlertedStillRings() {
        val ref = code(body = OTP, seen = 0)
        holdMemory.rows["made-up"] = HoldMemory.Row(ref, AT, wasAlerted = false)

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }

    // The id was another message's before.
    @Test
    fun aHeldFileOfAnotherDateSaysNothingOfThisMessage() {
        val ref = code(body = OTP, seen = 0)
        holdMemory.rows["made-up"] = HoldMemory.Row(ref, AT - 5, wasAlerted = true)

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }

    @Test
    fun oneAlertedOnTheCodesChannelIsOnlyNoted() {
        val ref = code()
        memory.note(key(ref), Heard.ON_CODES)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun whatIsReadSentOldBeforeTheFloorOrAnotherAppsDoesNotRing() {
        world.set { copy(isSmsCreatorTrusted = true) }
        world.floor.value = NOW - HOUR_MS
        code(isRead = true)
        code(box = MessageBox.SENT)
        code(at = NOW - 2 * HOUR_MS)
        code(at = NOW - 30 * HOUR_MS)
        code(creator = "other.app")

        run()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun aBlockedSenderDoesNotRing() {
        world.state.state =
            AlertState(blocked = setOf(AlertState().senderKeyOf(SENDER, null, world.numberFormatter())!!))
        code()

        run()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun oneInHandIsSkippedAndOnlyTheGivenRefsAreLookedAt() {
        val held = code()
        val other = code(at = AT - 10)
        val asked = code(at = AT - 20)
        world.inHand.take().savedAs(held)

        run(listOf(held, asked))

        assertEquals(listOf(key(asked, AT - 20).tag), world.alerted)
        assertEquals(false, other in rows.alerted)
    }

    @Test
    fun aMessageDeliveredTwiceRingsOnce() {
        listOf(AT - 10, AT).forEach { at ->
            val ref = world.sms(body = LATE, at = at, sentAt = AT - 500, seen = 1)
            messages[ref] = storedSms(id = ref.id, body = LATE, address = SENDER, dateMs = at, dateSentMs = AT - 500)
            rows.refs.add(ref)
            rows.dates[ref] = at
        }

        run()

        assertEquals(1, world.alerts.sounds.size)
    }

    @Test
    fun alertsNotAllowedLeaveItForNextTime() {
        world.alerts.end = AlertEnd.NOT_ALLOWED
        code()

        run()

        assertEquals(emptyList<MessageRef>(), rows.alerted)
    }

    @Test
    fun aRowOfAnotherDateIsOfAnotherMessage() {
        val ref = code()
        rows.dates[ref] = AT - 5

        run()

        assertEquals(emptyList<String>(), world.alerted)
    }

    @Test
    fun oneInHandIsLookedAtAgainOnceItsStepsAreOver() {
        val ref = code()
        val hand = world.inHand.take()
        hand.savedAs(ref)

        run()
        assertEquals(emptyList<MessageRef>(), again)
        hand.release()

        assertEquals(listOf(ref), again)
    }

    // Held back as a repeat when it came: after a restart nothing remembers that.
    @Test
    fun aRepeatOfAnAlertedDeliveryNeverRingsLate() {
        world.sms(body = LATE, at = AT, sentAt = AT - 500, seen = 1)
        val repeat = code()

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(repeat), rows.alerted)
    }

    @Test
    fun twoCopiesBothOwedRingOnceAndBothAreNoted() {
        val first = code()
        val second = code()

        run()

        assertEquals(listOf(key(first).tag), world.alerts.sounds)
        assertEquals(setOf(first, second), rows.alerted.toSet())
    }

    @Test
    fun aCodeThatSoundedWhileHeldIsNotAlertedAgainOnceItsRowIsThere() {
        val ref = code()
        val alerts = RecordedAlerts(world.alerts, memory) {}
        val held = AlertKey.Held("made-up")
        alerts.post(
            NewAlert(held, null, SENDER, OTP, null, AlertChannel.CODES, AlertWay.SOUND, AT, null, 1, AlertContent.TEXT),
        ) {
        }
        world.alerts.remove(held)
        world.alerts.posted.clear()
        holdMemory.rows[held.fileId] = HoldMemory.Row(ref, AT)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(ref), rows.alerted)
    }

    // After a restart and a swipe only the file told that it was alerted, and the quick check had found it then.
    @Test
    fun aCodeTheQuickCheckFoundWhileHeldAndAlertedIsNotAlertedAgain() {
        val ref = code(body = OTP, seen = 0)
        holdMemory.rows["made-up"] = HoldMemory.Row(ref, AT, wasAlerted = true)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun aCodeThatSoundedBeforeItsRowIsNotedAlsoWhenTheStoreCannotBeRead() {
        val ref = code()
        memory.note(key(ref), Heard.ON_CODES)
        messages.clear()

        run()

        assertEquals(listOf(ref), rows.alerted)
    }

    // The second copy was held back and marked, and is sorted already: the first is still owed its sound.
    @Test
    fun theFirstCopyRingsLateAlsoWhereOnlyItIsAskedFor() {
        val first = code()
        world.sms(body = LATE, at = AT, sentAt = AT - 500, seen = 1)

        run(listOf(first))

        assertEquals(listOf(key(first).tag), world.alerts.sounds)
    }

    // It rang on the codes channel as it came, and the process ended before its row was there to say so. Swiped
    // away since, so only the store still knows.
    @Test
    fun aCodeTheQuickCheckFindsAndTheStoreMarksAsAlertedIsOnlyNoted() {
        val ref = code(body = OTP)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(listOf(ref), rows.alerted)
    }

    @Test
    fun aCodeTheQuickCheckFindsThatWasNeverAlertedRings() {
        val ref = code(body = OTP, seen = 0)

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }

    // Its mark does not show that it was heard: the first alert may have gone to another channel, without a sound.
    private fun ringsAlthoughMarked(before: () -> Unit) {
        val ref = code(body = OTP)
        before()

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }

    private val senderKey get() = AlertState().senderKeyOf(SENDER, null, world.numberFormatter())!!

    @Test
    fun aMarkedCodeOfASenderNowMutedRings() =
        ringsAlthoughMarked { world.state.state = AlertState(muted = setOf(senderKey)) }

    @Test
    fun aMarkedCodeOfASenderOfASpamRuleRings() =
        ringsAlthoughMarked { world.state.state = AlertState(spam = setOf(senderKey)) }

    @Test
    fun aMarkedCodeOfAChatNowMutedRings() =
        ringsAlthoughMarked {
            val message = SavedMessage(Kept.Nowhere, SENDER, OTP, null, AT, null, AlertContent.TEXT)
            val chatKey = judge(message, world, BoundedCheck()).chatKey!!
            world.state.state = AlertState(mutedGroups = setOf(chatKey))
        }

    @Test
    fun aMarkedCodeRingsWhereTheCodesChannelHasNoSound() =
        ringsAlthoughMarked { world.alerts.silentChannels.add(AlertChannel.CODES) }

    @Test
    fun aMarkedCodeRingsWhereTheChannelOfAnUncheckedOneHasNoSound() =
        ringsAlthoughMarked { world.alerts.silentChannels.add(AlertChannel.OTHER) }

    @Test
    fun aMarkedCodeWhoseQuickCheckFailedOnArrivalRings() = ringsAlthoughMarked { world.floor.noteUnchecked(AT) }

    @Test
    fun aCodeAlertedWhileHeldRingsWhereItsFirstAlertMayHaveMadeNoSound() {
        val ref = code(body = OTP, seen = 0)
        holdMemory.rows["made-up"] = HoldMemory.Row(ref, AT, wasAlerted = true)
        world.floor.noteUnchecked(AT)

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }

    // The table of SMS has a marked message with this id, which says nothing of a picture message.
    @Test
    fun aPictureMessageIsNotTakenForTheSmsOfTheSameId() {
        val sms = world.sms(body = OTP, at = AT, sentAt = 0, seen = 1)
        val ref = MessageRef(MessageKind.MMS, sms.id)
        val from = listOf(Party(PartyRole.FROM, SENDER))
        messages[ref] = storedMms(id = ref.id, parties = from, dateMs = AT, parts = listOf(textPart(0, OTP)))
        rows.refs.add(ref)
        rows.dates[ref] = AT

        run()

        assertEquals(listOf(key(ref).tag), world.alerts.sounds)
    }
}
