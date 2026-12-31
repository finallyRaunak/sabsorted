package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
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
    private val memory = AlertMemory()
    private val holdMemory = HoldMemory()
    private val messages = mutableMapOf<MessageRef, StoredMessage>()
    private val again = mutableListOf<MessageRef>()

    private fun code(
        at: Long = AT,
        creator: String? = OWN_PACKAGE,
        isRead: Boolean = false,
        box: MessageBox = MessageBox.INBOX,
    ): MessageRef {
        val ref = world.sms(body = OTP, at = at, sentAt = at - 500, creator = creator, seen = 1)
        val sample =
            storedSms(
                id = ref.id,
                body = OTP,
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

    @Test
    fun aCodeWhoseFirstAlertMadeNoSoundSoundsOnceOnTheCodesChannel() {
        val ref = code()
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

    @Test
    fun oneThatSoundedOrWasHeldBackIsNotAlertedAgain() {
        memory.note(key(code()), Heard.SOUNDED)
        memory.note(key(code(at = AT - 10), AT - 10), Heard.HELD_BACK)

        run()

        assertEquals(emptyList<String>(), world.alerted)
        assertEquals(emptyList<MessageRef>(), rows.alerted)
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
            val ref = world.sms(body = OTP, at = at, sentAt = AT - 500, seen = 1)
            messages[ref] = storedSms(id = ref.id, body = OTP, address = SENDER, dateMs = at, dateSentMs = AT - 500)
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
        world.sms(body = OTP, at = AT, sentAt = AT - 500, seen = 1)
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
        val ref = code()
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
        world.sms(body = OTP, at = AT, sentAt = AT - 500, seen = 1)

        run(listOf(first))

        assertEquals(listOf(key(first).tag), world.alerts.sounds)
    }
}
