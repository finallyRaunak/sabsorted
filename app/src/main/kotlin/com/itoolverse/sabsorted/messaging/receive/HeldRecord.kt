// The bytes of one held message, the same in a file and in the reserve.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.store.NewSms
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/** A change of what is written takes a new number. */
private const val VERSION = 1
private const val SMS = 1
private const val RAW_SMS = 2
private const val NOTICE = 3
private const val RAW_COPY = 4

internal class HeldRecord(
    val message: HeldMessage,
    val appVersion: Long,
) {
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeByte(VERSION)
            out.writeLong(appVersion)
            out.writeLong(message.arrivedAtMs)
            when (message) {
                is HeldMessage.Sms -> {
                    out.write(message.sms)
                }

                is HeldMessage.RawSms -> {
                    out.writeByte(if (message.isCopy) RAW_COPY else RAW_SMS)
                    out.writeOptional(message.subId) { writeInt(it) }
                    out.writeOptional(message.format) { writeText(it) }
                    out.writeInt(message.pdus.size)
                    message.pdus.forEach { out.writeBytesWithLength(it) }
                }

                is HeldMessage.Notice -> {
                    out.writeByte(NOTICE)
                    out.writeOptional(message.subId) { writeInt(it) }
                    out.writeBoolean(message.isReadable)
                    out.writeBytesWithLength(message.bytes)
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun DataOutputStream.write(sms: NewSms) {
        writeByte(SMS)
        writeOptional(sms.subId) { writeInt(it) }
        writeOptional(sms.sender) { writeText(it) }
        writeText(sms.body)
        writeOptional(sms.sentAtMs) { writeLong(it) }
    }

    private fun <T : Any> DataOutputStream.writeOptional(
        value: T?,
        write: DataOutputStream.(T) -> Unit,
    ) {
        writeBoolean(value != null)
        if (value != null) write(value)
    }

    // Character by character, so that half a pair comes back as it was.
    private fun DataOutputStream.writeText(text: String) {
        writeInt(text.length)
        writeChars(text)
    }

    private fun DataOutputStream.writeBytesWithLength(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }

    companion object {
        /** Throws for bytes that are not a whole record of this version. */
        fun decode(bytes: ByteArray): HeldRecord =
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                require(input.readByte().toInt() == VERSION)
                val appVersion = input.readLong()
                val arrivedAtMs = input.readLong()
                HeldRecord(input.readMessage(arrivedAtMs), appVersion)
            }

        private fun DataInputStream.readMessage(arrivedAtMs: Long): HeldMessage {
            val kind = readByte().toInt()
            val subId = readOptional { readInt() }
            return when (kind) {
                SMS -> {
                    val sender = readOptional { readText() }
                    val body = readText()
                    HeldMessage.Sms(NewSms(sender, body, arrivedAtMs, readOptional { readLong() }, subId))
                }

                RAW_SMS, RAW_COPY -> {
                    val format = readOptional { readText() }
                    val pdus = List(readInt()) { readBytesWithLength() }
                    HeldMessage.RawSms(pdus, format, subId, arrivedAtMs, isCopy = kind == RAW_COPY)
                }

                NOTICE -> {
                    val isReadable = readBoolean()
                    HeldMessage.Notice(readBytesWithLength(), isReadable, subId, arrivedAtMs)
                }

                else -> {
                    error("kind")
                }
            }
        }

        private fun <T> DataInputStream.readOptional(value: DataInputStream.() -> T): T? =
            if (readBoolean()) value() else null

        private fun DataInputStream.readText(): String = String(CharArray(readInt()) { readChar() })

        private fun DataInputStream.readBytesWithLength() = ByteArray(readInt()).also(::readFully)
    }
}
