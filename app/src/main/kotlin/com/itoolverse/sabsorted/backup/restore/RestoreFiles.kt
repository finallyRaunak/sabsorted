// How a chosen file is read, now and after the app has ended.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.KeyWrapper
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.file.Wrapped
import com.itoolverse.sabsorted.data.user.RestoreSource
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream

/** Each call may block. [open] and [keyOf] may throw a BackupFileException. */
interface RestoreFiles {
    fun open(
        file: FileToRestore,
        unlock: Unlock,
    ): RecordSource

    /** The key of a protected backup. Null for any other file. */
    fun keyOf(
        file: FileToRestore,
        unlock: Unlock,
    ): BackupKey?

    /** [key] so that only this phone can use it again. Null when the phone cannot do that. */
    fun wrap(key: BackupKey): ByteArray?

    /** Null when it cannot be read any more. */
    fun unwrap(kept: ByteArray): BackupKey?

    /** Removes every key of a restore but the one [kept] was made with. */
    fun dropKeys(kept: ByteArray?)

    /** No more files are to be opened with [unlock]: what it holds of a passphrase is cleared. */
    fun forget(unlock: Unlock) {
        (unlock as? AutoCloseable)?.close()
    }
}

/** [wrapper] is one of its own: the backup removes keys of its wrapper that its key file does not name. */
class StoredRestoreFiles(
    private val reader: BackupReader,
    private val wrapper: KeyWrapper,
    private val stream: (uri: String) -> InputStream,
    private val xml: (open: () -> InputStream) -> RecordSource,
) : RestoreFiles {
    override fun open(
        file: FileToRestore,
        unlock: Unlock,
    ): RecordSource {
        val open = { stream(file.uri) }
        return if (file.source == RestoreSource.XML) xml(open) else reader.source(open, unlock)
    }

    override fun keyOf(
        file: FileToRestore,
        unlock: Unlock,
    ): BackupKey? {
        if (file.source == RestoreSource.XML) return null
        return reader.keyOf(stream(file.uri).use(reader::header), unlock)
    }

    override fun wrap(key: BackupKey): ByteArray? {
        val plain =
            written {
                writeInt(key.settings.memoryKib)
                writeInt(key.settings.iterations)
                writeInt(key.settings.lanes)
                writeInt(key.salt.size)
                write(key.salt)
                write(key.bytes)
            }
        val wrapped = wrapper.wrap(plain)
        plain.fill(0)
        return wrapped?.let {
            written {
                writeUTF(it.alias)
                write(it.bytes)
            }
        }
    }

    override fun unwrap(kept: ByteArray): BackupKey? {
        val plain = wrappedIn(kept)?.let(wrapper::unwrap) ?: return null
        return runCatching {
            val data = DataInputStream(plain.inputStream())
            val settings = Argon2Settings(data.readInt(), data.readInt(), data.readInt())
            val salt = ByteArray(data.readInt()).also(data::readFully)
            BackupKey(salt, settings, data.readBytes())
        }.getOrNull().also { plain.fill(0) }
    }

    override fun dropKeys(kept: ByteArray?) {
        val used = kept?.let(::wrappedIn)?.alias
        wrapper.aliases().filter { it != used }.forEach(wrapper::delete)
    }

    private fun wrappedIn(kept: ByteArray): Wrapped? =
        runCatching {
            val data = DataInputStream(kept.inputStream())
            Wrapped(data.readUTF(), data.readBytes())
        }.getOrNull()

    private fun written(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
}
