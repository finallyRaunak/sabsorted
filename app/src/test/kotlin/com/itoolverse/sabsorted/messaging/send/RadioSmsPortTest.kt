package com.itoolverse.sabsorted.messaging.send

import android.app.PendingIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

private class Request(
    val address: ResultAddress,
    val flags: Int,
)

private class Submitted(
    val parts: List<String>,
    val subId: Int,
    val sent: List<Request>,
    val delivered: List<Request>?,
)

private class FakeRadio : Radio<Request> {
    var active = listOf(Sim(3, 0, "SIM one"))
    var default = 3
    val submitted = mutableListOf<Submitted>()

    var isUnknown = false

    override fun sims() = active.takeUnless { isUnknown }

    override fun defaultSmsSubId() = default

    override fun divide(
        text: String,
        subId: Int,
    ) = listOf("$text for $subId")

    override fun request(
        address: ResultAddress,
        flags: Int,
    ) = Request(address, flags)

    override fun sendMultipart(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<Request>,
        delivered: List<Request>?,
    ) {
        submitted += Submitted(parts, subId, sent, delivered)
    }

    override fun bootCount() = 4

    override fun elapsedMs() = 900L

    override fun uptimeMs() = 700L
}

private fun addresses(
    count: Int,
    delivery: Boolean,
) = List(count) { ResultAddress(8, 1, it, delivery) }

class RadioSmsPortTest {
    private val radio = FakeRadio()

    private fun port(sdk: Int = 31) = RadioSmsPort(radio, sdk)

    private fun send(
        port: SmsPort,
        subId: Int = 3,
        parts: List<String> = listOf("Made-up."),
        sent: Int = parts.size,
        delivered: Int? = null,
    ) = port.send(NUMBER, parts, subId, addresses(sent, false), delivered?.let { addresses(it, true) })

    @Test
    fun nothingIsHandedOverWhileTheSimsAreNotKnown() {
        radio.isUnknown = true

        assertNull(port().sims())
        assertThrows(IllegalStateException::class.java) { send(port()) }
        assertEquals(emptyList<Submitted>(), radio.submitted)
    }

    @Test
    fun oneRequestPerPartGoesWithTheHandOver() {
        send(port(), parts = listOf("one", "two"), delivered = 2)

        val handed = radio.submitted.single()
        assertEquals(3, handed.subId)
        assertEquals(listOf("one", "two"), handed.parts)
        assertEquals(addresses(2, false), handed.sent.map { it.address })
        assertEquals(addresses(2, true), handed.delivered?.map { it.address })
    }

    @Test
    fun aRequestCanBeFilledInFromApi31AndNothingElseIsAsked() {
        send(port(sdk = 31), delivered = 1)
        send(port(sdk = 30))

        val (new, old) = radio.submitted
        assertEquals(PendingIntent.FLAG_MUTABLE, new.sent.single().flags)
        assertEquals(PendingIntent.FLAG_MUTABLE, new.delivered?.single()?.flags)
        assertEquals(0, old.sent.single().flags)
        assertNull(old.delivered)
    }

    @Test
    fun aSimThatIsNotActiveIsRefusedAndNoOtherTakesItsPlace() {
        assertThrows(IllegalStateException::class.java) { send(port(), subId = 4) }
        radio.active = emptyList()
        assertThrows(IllegalStateException::class.java) { send(port()) }

        assertEquals(0, radio.submitted.size)
    }

    @Test
    fun requestsThatDoNotMatchThePartsAreRefused() {
        assertThrows(IllegalStateException::class.java) { send(port(), sent = 0) }
        assertThrows(IllegalStateException::class.java) { send(port(), delivered = 2) }
        assertThrows(IllegalStateException::class.java) { send(port(), parts = emptyList()) }

        assertEquals(0, radio.submitted.size)
    }

    @Test
    fun whatAndroidSaysIsPassedOn() {
        assertEquals(listOf("text for 3"), port().parts("text", 3))
        assertEquals(3, port().defaultSmsSim())
        assertEquals(4, port().bootCount())
        assertEquals(900L, port().elapsedMs())
        assertEquals(700L, port().uptimeMs())
        radio.default = -1
        assertNull(port().defaultSmsSim())
    }
}
