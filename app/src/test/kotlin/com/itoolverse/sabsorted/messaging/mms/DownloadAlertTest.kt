package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isGroupChat
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CODE = "123456 is your OTP to sign in. Do not share it."

// The made-up number has no country, so its key is the digits as they are.
private const val SENDER_KEY_PART = "915550000001"

class DownloadAlertTest {
    private val world = DownloadWorld()

    @After
    fun close() = world.close()

    private val dateMs = START_MS / 1_000 * 1_000

    private fun keyOf(ref: MessageRef) = AlertKey.Row(ref, dateMs)

    /** A notice with its alert showing, then asked for. */
    private fun shownNotice(way: AlertWay = AlertWay.SOUND): MessageRef {
        val notice = world.notice()
        world.alertNotice(notice, dateMs, way)
        world.fetch(notice)
        return notice
    }

    private fun newRef() =
        MessageRef(
            MessageKind.MMS,
            world
                .inbox()
                .single()
                .ref.id,
        )

    private fun mutedSender(): AlertState {
        val key =
            com.itoolverse.sabsorted.data.identity
                .KeyMaker(
                    object : com.itoolverse.sabsorted.data.store.NumberFormatter {
                        override fun toE164(
                            number: String,
                            countryIso: String,
                        ): String? = null
                    },
                    com.itoolverse.sabsorted.data.identity
                        .OwnNumbers(),
                ).senderKey(LAB_SENDER, null)!!
                .value
        assertTrue(key, SENDER_KEY_PART in key)
        return AlertState(muted = setOf(key))
    }

    @Test
    fun theAlertOfTheMessageTakesThePlaceOfThatOfTheNoticeWithoutASound() {
        val notice = shownNotice()

        world.answer(textMessage("Hello"))

        val alert =
            world.alerts.posted
                .drop(1)
                .single()
        assertEquals(keyOf(newRef()), alert.key)
        assertEquals(AlertWay.SILENT, alert.way)
        assertEquals("Hello", alert.body)
        assertEquals(listOf<AlertKey>(keyOf(notice)), world.alerts.removed)
        assertTrue(world.pictures.isSeen(newRef().id))
    }

    @Test
    fun aNoticeAlertThatWasDismissedIsNotShownAgain() {
        val notice = shownNotice()
        world.alerts.remove(keyOf(notice))

        world.answer(textMessage("Hello"))

        assertEquals(1, world.alerts.posted.size)
        assertTrue(world.pictures.isSeen(newRef().id))
    }

    @Test
    fun aNoticeThatWasNeverAlertedLeavesAMessageThatIs() {
        val notice = world.notice(isSeen = false)
        world.fetch(notice)

        world.answer(textMessage("Hello"))

        assertEquals(
            keyOf(newRef()),
            world.alerts.posted
                .single()
                .key,
        )
        assertTrue(world.pictures.isSeen(newRef().id))
    }

    @Test
    fun aCodeSoundsOnceWhenTheNoticeMadeNoSound() {
        world.state.state = mutedSender()
        val notice = shownNotice(AlertWay.SILENT)

        world.answer(textMessage(CODE))
        world.recover()

        val alert =
            world.alerts.posted
                .drop(1)
                .single()
        assertEquals(keyOf(newRef()), alert.key)
        assertEquals(AlertWay.SOUND, alert.way)
        assertEquals(AlertChannel.CODES, alert.channel)
        assertEquals(listOf<AlertKey>(keyOf(notice)), world.alerts.removed)
        assertTrue(world.row().codeAlerted)
    }

    @Test
    fun aCodeAfterANoticeThatSoundedReplacesItSilently() {
        shownNotice()

        world.answer(textMessage(CODE))

        val alert =
            world.alerts.posted
                .drop(1)
                .single()
        assertEquals(AlertWay.SILENT, alert.way)
        assertEquals(AlertChannel.CODES, alert.channel)
    }

    // To two numbers beside this phone's, which is not known here: three people.
    private fun groupMessage(text: String) =
        retrievedMessage(PLAIN to text.toByteArray(), to = listOf("+915550000009", "+915550000008"))

    private fun assertKeyOfTheWholeChat(alert: NewAlert) {
        val key = alert.chatKey.orEmpty()
        assertTrue("a group's key", isGroupChat(key))
        assertTrue("the sender is in it", SENDER_KEY_PART in key)
    }

    @Test
    fun theAlertOfAGroupMessageCarriesTheKeyOfTheWholeChat() {
        shownNotice()

        world.answer(groupMessage("Hello"))

        val alert = world.alerts.posted.last()
        assertKeyOfTheWholeChat(alert)
        assertEquals(KeyMaker(NoNumbers, OwnNumbers()).chatKey(world.inbox().single(), null), alert.chatKey)
    }

    @Test
    fun aGroupMessageThatCannotBeStoredAlertsUnderTheKeyOfTheWholeChat() {
        world.state.state = mutedSender()
        shownNotice(AlertWay.SILENT)
        world.tables.refusedMessages = 2

        world.answer(groupMessage(CODE))

        assertKeyOfTheWholeChat(world.alerts.posted.last())
    }

    @Test
    fun aDirectMessageKeepsTheKeyOfTheSendersChat() {
        world.own = OwnNumbers(listOf("+915550000009"))
        shownNotice()

        world.answer(textMessage("Hello"))

        val key =
            world.alerts.posted
                .last()
                .chatKey
                .orEmpty()
        assertEquals(KeyMaker(NoNumbers, world.own).chatKey(world.inbox().single(), null), key)
        assertFalse(isGroupChat(key))
    }

    private fun lastWay() =
        world.alerts.posted
            .last()
            .way

    @Test
    fun aCodeSoundsWhenTheSenderWasMutedOnlyUntilTheDownload() {
        world.state.state = mutedSender()
        shownNotice(AlertWay.SILENT)
        world.state.state = AlertState()

        world.answer(textMessage(CODE))

        assertEquals(AlertWay.SOUND, lastWay())
    }

    @Test
    fun aCodeSoundsThoughTheMuteEndedAndTheProcessStartedAgain() {
        world.state.state = mutedSender()
        shownNotice(AlertWay.SILENT)
        world.state.state = AlertState()
        world.restart()

        world.answer(textMessage(CODE))

        assertEquals(AlertWay.SOUND, lastWay())
    }

    @Test
    fun aSenderMutedAfterTheNoticeSoundedStaysSilent() {
        shownNotice()
        world.state.state = mutedSender()

        world.answer(textMessage(CODE))

        assertEquals(AlertWay.SILENT, lastWay())
    }

    // Nothing tells a later process whether the notice sounded.
    @Test
    fun aCodeSoundsOnceMoreRatherThanNeverAfterARestart() {
        shownNotice()
        world.restart()

        world.answer(textMessage(CODE))

        assertEquals(AlertWay.SOUND, lastWay())
    }

    @Test
    fun aBlockedSenderStaysQuiet() {
        world.state.state = AlertState(blocked = mutedSender().muted)
        val notice = world.notice()
        world.fetch(notice)

        world.answer(textMessage(CODE))

        assertTrue(world.alerts.posted.all { it.way == AlertWay.HOLD_BACK })
    }

    @Test
    fun aCodeThatCannotBeStoredSoundsOnceUnderTheNoticesTag() {
        world.state.state = mutedSender()
        val notice = shownNotice(AlertWay.SILENT)
        world.tables.refusedMessages = 2

        world.answer(textMessage(CODE))
        world.recover()

        val first =
            world.alerts.posted
                .drop(1)
                .single()
        assertEquals(keyOf(notice), first.key)
        assertEquals(AlertWay.SOUND, first.way)
        assertEquals(CODE, first.body)
        world.recover()

        assertEquals(
            listOf(AlertWay.SOUND, AlertWay.SILENT),
            world.alerts.posted
                .drop(1)
                .map { it.way },
        )
    }
}

internal fun noticeAlert(
    ref: MessageRef,
    atMs: Long,
    way: AlertWay = AlertWay.SOUND,
) = NewAlert(
    key = AlertKey.Row(ref, atMs),
    chatKey = null,
    sender = LAB_SENDER,
    body = null,
    codes = null,
    channel = AlertChannel.OTHER,
    way = way,
    listDateMs = atMs,
    receivedElapsedMs = null,
    subId = 1,
    content = AlertContent.PICTURE_WAITING,
)
