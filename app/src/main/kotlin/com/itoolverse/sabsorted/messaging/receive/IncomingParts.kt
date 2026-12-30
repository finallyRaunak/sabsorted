// The parts of one delivery, joined into one message.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.NewSms

/** One part as it could be read. [sentAtMs] is 0 when the network gave no time. */
class SmsPart(
    val sender: String?,
    val body: String,
    val sentAtMs: Long,
) {
    override fun toString() = "SmsPart(content hidden)"
}

/** Null, or a throw, for a part that cannot be read. */
fun interface PduReader {
    fun read(
        pdu: ByteArray,
        format: String?,
    ): SmsPart?
}

/** A delivery as Android handed it over, not yet read. */
class IncomingSms(
    val pdus: List<ByteArray>,
    val format: String?,
    val subId: Int?,
) {
    override fun toString() = "IncomingSms(${pdus.size} parts)"
}

/** [sms] is null when no part could be read. */
class JoinedSms(
    val sms: NewSms?,
    val isPartMissing: Boolean,
)

fun IncomingSms.join(
    reader: PduReader,
    arrivedAtMs: Long,
): JoinedSms {
    val parts =
        pdus.map { pdu ->
            if (pdu.isEmpty()) null else runCatching { reader.read(pdu, format) }.getOrNull()
        }
    val read = parts.filterNotNull()
    if (read.isEmpty()) return JoinedSms(null, isPartMissing = false)
    val sms =
        NewSms(
            sender = read.firstNotNullOfOrNull { it.sender },
            body = read.joinToString("") { it.body },
            arrivedAtMs = arrivedAtMs,
            sentAtMs = read.firstOrNull { it.sentAtMs > 0 }?.sentAtMs,
            subId = subId,
        )
    return JoinedSms(sms, isPartMissing = read.size < parts.size)
}

/** The delivery as it came, to be kept until it can be read. */
fun IncomingSms.asRaw(
    arrivedAtMs: Long,
    isCopy: Boolean = false,
): HeldMessage = HeldMessage.RawSms(pdus, format, subId, arrivedAtMs, isCopy)
