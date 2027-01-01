// The snapshot file: three lines, the format version, a checksum and the state.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.CRC32

/** A change of what is written takes a new number. */
private const val VERSION = "2"
private const val LINES = 3

class StoredAlertStateFile(
    private val path: File,
    private val files: SafeFiles = SafeFiles(),
) : AlertStateFile {
    override fun read(): AlertState? = runCatching { decode(path.readText()) }.getOrNull()

    override fun update(change: (AlertState?) -> AlertState?): Boolean =
        synchronized(lock) {
            runCatching {
                val now = read()
                val next = change(now)
                if (next != null) files.replace(path, encode(next))
                // One that is there and cannot be read may still hold what was to be changed.
                next != null || now != null || !path.exists()
            }.getOrDefault(false)
        }

    override fun delete(): Boolean =
        synchronized(lock) {
            runCatching {
                files.delete(path)
                files.sync(files.folderOf(path))
            }.isSuccess
        }

    private fun checksum(
        version: String,
        payload: String,
    ) = CRC32().apply { update("$version\n$payload".toByteArray()) }.value

    private fun encode(state: AlertState): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { it.writeState(state) }
        val payload = Base64.getEncoder().encodeToString(bytes.toByteArray())
        return "$VERSION\n${checksum(VERSION, payload)}\n$payload"
    }

    private fun decode(text: String): AlertState {
        val lines = text.split('\n')
        require(lines.size == LINES)
        val (version, sum, payload) = lines
        require(version == VERSION && sum.toLong() == checksum(version, payload))
        return DataInputStream(ByteArrayInputStream(Base64.getDecoder().decode(payload))).use { it.readState() }
    }

    private fun DataOutputStream.writeState(state: AlertState) {
        listOf(state.blocked, state.muted, state.trusted, state.spam, state.mutedGroups).forEach { writeTexts(it) }
        writeInt(state.simCountries.size)
        state.simCountries.forEach { (subId, country) ->
            writeInt(subId)
            writeUTF(country)
        }
        with(state.privacy) {
            listOf(appLock, hideOnLockScreen, copyCodesAutomatically, copyCodesWhileLocked, copyButtonInAlerts)
                .forEach { writeBoolean(it) }
        }
        writeBoolean(state.anyAbroad)
    }

    // In the order written: arguments are read from the first to the last.
    private fun DataInputStream.readState() =
        AlertState(
            blocked = readTexts(),
            muted = readTexts(),
            trusted = readTexts(),
            spam = readTexts(),
            mutedGroups = readTexts(),
            simCountries = List(readInt()) { readInt() to readUTF() }.toMap(),
            privacy = AlertPrivacy(readBoolean(), readBoolean(), readBoolean(), readBoolean(), readBoolean()),
            anyAbroad = readBoolean(),
        )

    // A chat key of a large group is longer than some shorter forms allow.
    private fun DataOutputStream.writeTexts(texts: Set<String>) {
        writeInt(texts.size)
        texts.forEach {
            val bytes = it.toByteArray()
            writeInt(bytes.size)
            write(bytes)
        }
    }

    private fun DataInputStream.readTexts(): Set<String> =
        List(readInt()) { String(ByteArray(readInt()).also(::readFully)) }.toSet()

    private companion object {
        /** One for the process: every instance writes the same file. */
        val lock = Any()
    }
}
