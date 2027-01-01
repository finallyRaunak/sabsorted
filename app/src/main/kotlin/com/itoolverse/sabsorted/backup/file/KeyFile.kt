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

/** Bytes wrapped with the key named [alias]. */
class Wrapped(
    val alias: String,
    val bytes: ByteArray,
)

/**
 * Wraps bytes with keys that never leave the phone. Each [wrap] makes a key of its own name and touches no other,
 * so that what an older key wrapped still opens until its owner deletes that key. One instance serves one owner:
 * [aliases] names only its keys.
 */
interface KeyWrapper {
    /** Null when it cannot. */
    fun wrap(bytes: ByteArray): Wrapped?

    /** Null when it cannot. */
    fun unwrap(wrapped: Wrapped): ByteArray?

    fun aliases(): Set<String>

    fun delete(alias: String)
}

/** One instance for the process: a read removes keys left over, and must not run while a write makes one. */
class FileKeyFile(
    private val file: File,
    private val wrapper: KeyWrapper,
    private val files: SafeFiles = SafeFiles(),
) : KeyFile {
    // Only a file that is surely not there means never on. Anything unsure counts as lost, never as open.
    @Synchronized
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

    @Synchronized
    override fun read(): Protection? =
        runCatching {
            check(file.length() <= MAX_FILE)
            val text = file.readText()
            val stored = if (text == NO_PASSPHRASE) null else wrappedIn(text)
            val protection =
                if (stored == null) Protection.None else wrapper.unwrap(stored)?.let(::keySetOf)
            // Only once the file has been understood: until then no key is known to be left over.
            if (protection != null) removeKeysBut(stored?.alias)
            protection
        }.getOrNull()

    @Synchronized
    override fun write(protection: Protection): Boolean =
        runCatching {
            val wrapped = (protection as? Protection.Passphrase)?.let(::wrap)
            val text =
                if (wrapped == null) {
                    NO_PASSPHRASE
                } else {
                    val encoded = Base64.getEncoder().encodeToString(wrapped.bytes)
                    "$KEY_START${wrapped.alias}\n$encoded$KEY_END"
                }
            files.folderOf(file).mkdirs()
            files.replace(file, text)
            // Not before: until the file is on disk, the old one and its key are what counts.
            removeKeysBut(wrapped?.alias)
        }.isSuccess

    private fun wrappedIn(text: String): Wrapped {
        check(text.startsWith(KEY_START) && text.endsWith(KEY_END))
        val lines = text.substring(KEY_START.length, text.length - KEY_END.length).split('\n')
        check(lines.size == 2)
        return Wrapped(lines[0], Base64.getDecoder().decode(lines[1]))
    }

    /** A key that stays behind does no harm and is tried again at the next read. */
    private fun removeKeysBut(alias: String?) {
        runCatching {
            val leftOver = wrapper.aliases() - setOfNotNull(alias)
            if (leftOver.isNotEmpty()) {
                // The name of the file may not be on disk yet, if a write ended just before this.
                files.sync(files.folderOf(file))
                leftOver.forEach(wrapper::delete)
            }
        }
    }

    /** Settings, salt, key and hint as one block, which is wrapped whole. */
    private fun wrap(protection: Protection.Passphrase): Wrapped {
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
        val set = out.toByteArray()
        val wrapped = wrapper.wrap(set)
        set.fill(0)
        return checkNotNull(wrapped)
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
