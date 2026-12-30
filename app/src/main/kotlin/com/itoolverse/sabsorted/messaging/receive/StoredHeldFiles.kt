// Held messages on disk: one file each, else a place in the reserve.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.model.MessageRef
import java.io.File
import java.util.UUID

private const val HELD = ".held"
private const val BESIDE = ".beside"
private const val TEMPORARY = ".tmp"
private const val TRIED = 1
private const val ALERTED = 2

/**
 * [folder] holds message text and is to stay out of every backup. A file is one line of checksum and one of
 * contents, and is replaced whole (DATA-38).
 */
@Suppress("TooManyFunctions") // Those of HeldFiles and what they share.
class StoredHeldFiles(
    private val folder: File,
    private val reserve: ReserveFile,
    private val appVersion: Long,
    private val files: SafeFiles = SafeFiles(),
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : HeldFiles {
    // A new file has a name of its own, so writing it takes no lock.
    override fun hold(message: HeldMessage): String? =
        runCatching {
            val id = newId()
            val record = HeldRecord(message, appVersion).encode()
            id.takeIf { create(fileOf(id), record) { reserve.put(id, record) } }
        }.getOrNull()

    override fun list(): List<HeldFile> =
        runCatching {
            val inFiles =
                folder.listFiles { file -> file.name.endsWith(HELD) }.orEmpty().mapNotNull { file ->
                    runCatching {
                        val contents = readHeldText(file)
                        held(file.name.removeSuffix(HELD), contents.flags, contents.record)
                    }.getOrNull()
                }
            val inReserve =
                reserve.entries().mapNotNull { runCatching { held(it.id, it.flags, it.payload) }.getOrNull() }
            (inFiles + inReserve).sortedBy { it.message.arrivedAtMs }
        }.getOrDefault(emptyList())

    override fun markTried(id: String): Boolean = mark(id, TRIED, true)

    override fun markAlerted(
        id: String,
        alerted: Boolean,
    ): Boolean = mark(id, ALERTED, alerted)

    override fun delete(id: String): Boolean =
        synchronized(lock) {
            runCatching {
                val file = fileOf(id)
                if (file.exists()) {
                    files.delete(file)
                    files.sync(folder)
                }
                reserve.free(id)
            }.getOrDefault(false)
        }

    override fun keepBeside(
        ref: MessageRef,
        dateMs: Long,
        raw: HeldMessage,
    ): Boolean = runCatching { create(besideOf(ref, dateMs), HeldRecord(raw, appVersion).encode()) }.getOrDefault(false)

    override fun isPartMissing(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean = runCatching { besideOf(ref, dateMs).exists() }.getOrDefault(false)

    override fun deleteBeside(
        ref: MessageRef,
        dateMs: Long,
    ): Boolean =
        synchronized(lock) {
            runCatching {
                val file = besideOf(ref, dateMs)
                files.delete(File(file.path + TEMPORARY))
                if (file.exists()) {
                    files.delete(file)
                    files.sync(folder)
                }
            }.isSuccess
        }

    private fun fileOf(id: String) = File(folder, id + HELD)

    private fun besideOf(
        ref: MessageRef,
        dateMs: Long,
    ) = File(folder, "${ref.kind}-${ref.id}-$dateMs$BESIDE")

    private fun held(
        id: String,
        flags: Int,
        bytes: ByteArray,
    ): HeldFile {
        val record = HeldRecord.decode(bytes)
        return HeldFile(id, record.message, flags and TRIED != 0, flags and ALERTED != 0, record.appVersion)
    }

    /**
     * Writes a new file. When that is not confirmed, [elsewhere] is asked to take the message, and a file that is
     * there goes only if it did: it may be the one copy. A file is there only once all of it was written.
     */
    private fun create(
        file: File,
        record: ByteArray,
        elsewhere: () -> Boolean = { false },
    ): Boolean {
        runCatching {
            if (!folder.isDirectory) {
                folder.mkdirs()
                files.sync(files.folderOf(folder))
            }
        }
        val isConfirmed = runCatching { files.replace(file, heldText(0, record)) }.isSuccess
        // Before the other place is tried, so that the space is free.
        if (!isConfirmed) runCatching { files.delete(File(file.path + TEMPORARY)) }
        val isElsewhere = !isConfirmed && elsewhere()
        if (isElsewhere) runCatching { files.delete(file) }
        return isConfirmed || isElsewhere || file.exists()
    }

    // Under the lock of delete, so that a mark never brings a deleted file back.
    private fun mark(
        id: String,
        flag: Int,
        on: Boolean,
    ): Boolean =
        synchronized(lock) {
            runCatching {
                val file = fileOf(id)
                if (!file.exists()) return@runCatching reserve.setFlag(id, flag, on)
                val contents = readHeldText(file)
                val flags = if (on) contents.flags or flag else contents.flags and flag.inv()
                runCatching { files.replace(file, heldText(flags, contents.record)) }
                    .onFailure { files.delete(File(file.path + TEMPORARY)) }
                    .isSuccess
            }.getOrDefault(false)
        }

    private companion object {
        /** One for the process: every instance writes the same files. */
        val lock = Any()
    }
}
