// What backup, restore and removal have on the phone that outlives the process: the picked folder, the key
// file, the notes of a run, the exported files; and what happens in the middle of their work.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.KeyMaker
import com.itoolverse.sabsorted.backup.file.KeyWrapper
import com.itoolverse.sabsorted.backup.file.Wrapped
import com.itoolverse.sabsorted.backup.run.FakeFolder
import com.itoolverse.sabsorted.backup.run.FakeKeyFile
import com.itoolverse.sabsorted.backup.run.FakeScheduler
import com.itoolverse.sabsorted.backup.run.MemoryNotes
import com.itoolverse.sabsorted.backup.run.QuickKeys
import com.itoolverse.sabsorted.data.model.MessageRef

/** A word in every made-up message, which is then looked for where no message may be. */
internal const val MARKER = "zzmarker"

internal class LongPhone(
    phone: Phone,
) {
    val folder = FakeFolder()
    val keyFile = FakeKeyFile()
    val notes = MemoryNotes()
    val scheduler = FakeScheduler()

    /** XML files the person exported, by uri. */
    val exports = LinkedHashMap<String, ByteArray>()

    /** Every key a passphrase was made into: a restore is given the one that fits, and derives nothing. */
    val keys = mutableListOf<BackupKey>()

    val keyMaker =
        object : KeyMaker by QuickKeys() {
            override fun derive(
                passphrase: CharArray,
                salt: ByteArray,
                settings: Argon2Settings,
            ) = QuickKeys().derive(passphrase, salt, settings).also { keys += it }
        }

    val wrapper =
        object : KeyWrapper {
            private val kept = LinkedHashMap<String, ByteArray>()
            private var made = 0

            override fun wrap(bytes: ByteArray): Wrapped {
                val alias = "made-up-${++made}"
                kept[alias] = bytes.copyOf()
                return Wrapped(alias, alias.toByteArray())
            }

            override fun unwrap(wrapped: Wrapped) = kept[wrapped.alias]?.copyOf()

            override fun aliases() = kept.keys.toSet()

            override fun delete(alias: String) {
                kept -= alias
            }
        }

    /** The message the removal is at, so that the person can act on that very one. */
    var removing: MessageRef? = null

    /** The next file written is damaged as it is closed, as by a bad disk. */
    var spoilNextWrite = false

    init {
        folder.step = { name ->
            phone.gate(name.substringAfter(' '))
            if (name == "after close" && spoilNextWrite) {
                spoilNextWrite = false
                folder.files.values
                    .lastOrNull()
                    ?.let { file -> if (file.bytes.isNotEmpty()) file.bytes[file.bytes.size / 2]++ }
            }
        }
    }
}
