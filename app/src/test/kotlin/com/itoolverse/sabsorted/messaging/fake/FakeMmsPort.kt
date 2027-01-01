package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.mms.MmsAddress
import com.itoolverse.sabsorted.messaging.mms.MmsPort

/** One call to Android. */
class MmsCall(
    val location: String,
    val file: String,
    val subId: Int?,
    val address: MmsAddress,
)

/** Android's side of fetching, which only takes notes. */
class FakeMmsPort : MmsPort {
    val fetches = mutableListOf<MmsCall>()
    val answers = mutableListOf<MmsCall>()
    val released = mutableListOf<String>()
    var roaming = false
    var throws = false
    var appends = false

    /** The SIMs whose setting was read. */
    val appendAsks = mutableListOf<Int?>()
    var configThrows = false
    var roamingThrowsFor: Int? = null
    var fetchError: Error? = null
    var onSend: () -> Unit = {}
    var boot = 3
    var elapsed = 10_000L

    override fun fetch(
        location: String,
        file: String,
        subId: Int?,
        address: MmsAddress,
    ) {
        fetchError?.let { throw it }
        check(!throws) { "made-up failure" }
        fetches += MmsCall(location, file, subId, address)
    }

    override fun send(
        file: String,
        location: String,
        subId: Int?,
        address: MmsAddress,
    ) {
        check(!throws) { "made-up failure" }
        onSend()
        answers += MmsCall(location, file, subId, address)
    }

    override fun appendsTransactionId(subId: Int?): Boolean {
        appendAsks += subId
        check(!configThrows) { "made-up failure" }
        return appends
    }

    override fun release(file: String) {
        released += file
    }

    override fun isRoaming(subId: Int?): Boolean {
        check(subId == null || subId != roamingThrowsFor) { "made-up failure" }
        return roaming
    }

    override fun bootCount() = boot

    override fun elapsedMs() = elapsed
}
