package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.send.ResultAddress
import com.itoolverse.sabsorted.messaging.send.Sim
import com.itoolverse.sabsorted.messaging.send.SmsPort

class HandOver(
    val address: String,
    val parts: List<String>,
    val subId: Int,
    val sent: List<ResultAddress>,
    val delivered: List<ResultAddress>?,
) {
    override fun toString() = "HandOver(content hidden)"
}

/** Records every hand-over. A part here holds [partLength] characters, which is not how Android counts. */
class FakeSmsPort : SmsPort {
    val active = mutableListOf(Sim(1, 0, "SIM one"), Sim(2, 1, "SIM two"))
    val handOvers = mutableListOf<HandOver>()
    var defaultSim: Int? = 1
    var partLength = 160
    var boot = 1
    var elapsed = 0L
    var throwsBeforeRecording = false
    var throwsAfterRecording = false

    fun takeOut(subId: Int) {
        active.removeAll { it.subId == subId }
    }

    override fun sims(): List<Sim> = active.toList()

    override fun defaultSmsSim(): Int? = defaultSim

    override fun parts(
        text: String,
        subId: Int,
    ): List<String> = text.chunked(partLength).ifEmpty { listOf("") }

    override fun send(
        address: String,
        parts: List<String>,
        subId: Int,
        sent: List<ResultAddress>,
        delivered: List<ResultAddress>?,
    ) {
        check(!throwsBeforeRecording) { "made up failure" }
        check(active.any { it.subId == subId }) { "sim" }
        handOvers += HandOver(address, parts, subId, sent, delivered)
        check(!throwsAfterRecording) { "made up failure" }
    }

    override fun bootCount() = boot

    override fun elapsedMs() = elapsed
}
