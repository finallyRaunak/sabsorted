package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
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
    ) = refs - alerted.toSet()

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
    private val messages = mutableMapOf<MessageRef, StoredMessage>()

    private fun code(
        at: Long = AT,
        creator: String? = OWN_PACKAGE,
        isRead: Boolean = false,
        box: MessageBox = MessageBox.INBOX,
    ): MessageRef {
        val ref = world.sms(body = OTP, at = at, sentAt = at - 500, creator = creator, seen = 1)
        val sample = storedSms(id = ref.id, body = OTP, address = SENDER, dateMs = at, box = box, isRead = isRead)
        messages[ref] = sample
        rows.refs.add(ref)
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
                unsavedWaitMs = 0,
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
    fun oneNotHeardOfByThisProcessIsSilentWhereItsAlertStillShows() {
        val shown = code()
        val gone = code(at = AT - 10)
        world.alerts.listed.add(key(shown).tag)

        run()

        assertEquals(listOf(key(gone, AT - 10).tag), world.alerts.sounds)
        assertEquals(setOf(shown, gone), rows.alerted.toSet())
    }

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
}
