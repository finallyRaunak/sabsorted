// What the file of a held message holds: a line of checksum and a line of contents, its marks and its record.

package com.itoolverse.sabsorted.messaging.receive

import java.io.File
import java.util.Base64
import java.util.zip.CRC32

internal class HeldContents(
    val flags: Int,
    val record: ByteArray,
)

internal fun heldText(
    flags: Int,
    record: ByteArray,
): String {
    val payload = Base64.getEncoder().encodeToString(byteArrayOf(flags.toByte()) + record)
    return "${checksum(payload)}\n$payload"
}

/** Throws for a file that is not whole. */
internal fun readHeldText(file: File): HeldContents {
    val (sum, payload) = file.readText().split('\n')
    require(sum.toLong() == checksum(payload))
    val bytes = Base64.getDecoder().decode(payload)
    return HeldContents(bytes[0].toInt(), bytes.copyOfRange(1, bytes.size))
}

private fun checksum(payload: String) = CRC32().apply { update(payload.toByteArray()) }.value
