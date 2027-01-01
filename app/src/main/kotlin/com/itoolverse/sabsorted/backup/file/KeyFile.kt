package com.itoolverse.sabsorted.backup.file

import com.itoolverse.sabsorted.data.db.SafeFiles
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64

private const val FIRST_LINE = "ssbak-key 1\n"
private const val NO_PASSPHRASE = "${FIRST_LINE}none\n"
private const val KEY_START = "${FIRST_LINE}key\n"
private const val KEY_END = "\nend\n"
private const val MAX_FILE = 4_096L

/** [LOST]: the file is there and cannot be read or unwrapped. The passphrase is needed again. */
enum class KeyState { NEVER_ON, OPEN, PROTECTED, LOST }

/** The private file that says how backups are made. It never holds a passphrase. */
interface KeyFile {
    fun state(): KeyState

    /** Null when backup was never on, and when the key is lost. */
    fun read(): Protection?

    /** Replaces the file in one write. False when that did not happen. */
    fun write(protection: Protection): Boolean
}

/** Wraps bytes with a key that never leaves the phone. Null when it cannot. */
interface KeyWrapper {
    fun wrap(bytes: ByteArray): ByteArray?

    fun unwrap(bytes: ByteArray): ByteArray?
}

class FileKeyFile(
    private val file: File,
    private val wrapper: KeyWrapper,
    private val files: SafeFiles = SafeFiles(),
) : KeyFile {
    // Only a file that is surely not there means never on. Anything unsure counts as lost, never as open.
    override fun state(): KeyState =
        if (Files.notExists(file.toPath())) {
            KeyState.NEVER_ON
        } else {
            when (read()) {
                Protection.None -> KeyState.OPEN
                is Protection.Passphrase -> KeyState.PROTECTED
                null -> KeyState.LOST
            }
        }

    override fun read(): Protection? =
        runCatching {
            check(file.length() <= MAX_FILE)
            val text = file.readText()
            if (text == NO_PASSPHRASE) return@runCatching Protection.None
            check(text.startsWith(KEY_START) && text.endsWith(KEY_END))
            val wrapped = Base64.getDecoder().decode(text.substring(KEY_START.length, text.length - KEY_END.length))
            wrapper.unwrap(wrapped)?.let(::keySetOf)
        }.getOrNull()

    override fun write(protection: Protection): Boolean =
        runCatching {
            val text =
                when (protection) {
                    Protection.None -> {
                        NO_PASSPHRASE
                    }

                    is Protection.Passphrase -> {
                        val set = keySet(protection)
                        val wrapped = wrapper.wrap(set)
                        set.fill(0)
                        KEY_START + Base64.getEncoder().encodeToString(checkNotNull(wrapped)) + KEY_END
                    }
                }
            files.folderOf(file).mkdirs()
            files.replace(file, text)
        }.isSuccess

    /** Settings, salt, key and hint as one block, which is wrapped whole. */
    private fun keySet(protection: Protection.Passphrase): ByteArray {
        val key = protection.key
        // A longer one would make a file that no longer reads back.
        check(
            protection.hint
                .orEmpty()
                .toByteArray()
                .size <= MAX_HINT_BYTES,
        )
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(key.settings.memoryKib)
            writeInt(key.settings.iterations)
            writeByte(key.settings.lanes)
            writeByte(key.salt.size)
            write(key.salt)
            write(key.bytes)
            writeUTF(protection.hint.orEmpty())
        }
        return out.toByteArray()
    }

    private fun keySetOf(bytes: ByteArray): Protection.Passphrase {
        val data = DataInputStream(bytes.inputStream())
        val settings = Argon2Settings(data.readInt(), data.readInt(), data.readUnsignedByte())
        val salt = ByteArray(data.readUnsignedByte()).also(data::readFully)
        val key = ByteArray(KEY_BYTES).also(data::readFully)
        val hint = data.readUTF().ifEmpty { null }
        check(data.available() == 0)
        return Protection.Passphrase(BackupKey(salt, settings, key), hint)
    }
}
