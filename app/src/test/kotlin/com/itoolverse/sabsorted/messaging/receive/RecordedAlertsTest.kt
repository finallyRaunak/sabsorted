package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertEnd
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.alert.NewAlert
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.parser.AlertChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordedAlertsTest {
    private val alerts = FakeMessageAlerts()
    private val memory = AlertMemory()
    private val onCodes = mutableListOf<AlertKey.Row>()
    private val recorded = RecordedAlerts(alerts, memory) { onCodes.add(it) }
    private val key = AlertKey.Row(MessageRef(MessageKind.SMS, 1), NOW)

    private fun alert(
        channel: AlertChannel,
        way: AlertWay = AlertWay.SOUND,
    ) = NewAlert(key, null, SENDER, "made up", null, channel, way, NOW, null, 1, AlertContent.TEXT)

    @Test
    fun anAlertShowingOnTheCodesChannelIsToldOf() {
        recorded.post(alert(AlertChannel.CODES)) {}

        assertEquals(Heard.ON_CODES, memory.of(key))
        assertEquals(listOf(key), onCodes)
    }

    @Test
    fun aSoundElsewhereASilenceAndAHoldingBackAreToldApart() {
        recorded.postMissed(alert(AlertChannel.OFFERS)) {}
        assertEquals(Heard.SILENT, memory.of(key))
        recorded.post(alert(AlertChannel.OTHER, AlertWay.HOLD_BACK)) {}
        assertEquals(Heard.HELD_BACK, memory.of(key))
        recorded.replace(AlertKey.Held("a"), alert(AlertChannel.OTHER)) {}
        assertEquals(Heard.SOUNDED, memory.of(key))
        recorded.post(alert(AlertChannel.OTHER, AlertWay.SILENT)) {}
        assertEquals(Heard.SOUNDED, memory.of(key))
        assertEquals(emptyList<AlertKey.Row>(), onCodes)
    }

    // A muted sender's code is on that channel too, and nobody heard it.
    @Test
    fun anAlertPostedSilentlyOnTheCodesChannelIsNotNotedAsHeard() {
        recorded.post(alert(AlertChannel.CODES, AlertWay.SILENT)) {}

        assertEquals(Heard.SILENT, memory.of(key))
        assertEquals(listOf(key), onCodes)
    }

    // A code found later in it, or in its picture, still has to be heard. Also where the channel cannot be asked.
    @Test
    fun anAlertOnAChannelWithoutASoundIsNotNotedAsHeard() {
        alerts.silentChannels.add(AlertChannel.OTHER)

        recorded.post(alert(AlertChannel.OTHER)) {}

        assertEquals(Heard.SILENT, memory.of(key))
    }

    // Else it would be rung for again each time it is looked at.
    @Test
    fun aCodeRungOnTheCodesChannelIsDoneAlsoWhereThatHasNoSound() {
        alerts.silentChannels.add(AlertChannel.CODES)

        recorded.post(alert(AlertChannel.CODES)) {}

        assertEquals(Heard.ON_CODES, memory.of(key))
    }

    @Test
    fun whatDidNotShowIsNotNoted() {
        alerts.end = AlertEnd.NOT_SHOWING
        var ended: AlertEnd? = null

        recorded.post(alert(AlertChannel.CODES)) { ended = it }

        assertNull(memory.of(key))
        assertEquals(AlertEnd.NOT_SHOWING, ended)
    }

    @Test
    fun onlyTheLatestAreKept() {
        val small = AlertMemory(most = 1)
        small.note(key, Heard.SOUNDED)
        small.note(AlertKey.Row(MessageRef(MessageKind.SMS, 2), NOW), Heard.SOUNDED)

        assertNull(small.of(key))
    }
}
