// Held messages on disk: one file each, else a place in the reserve.

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.model.MessageRef
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val HELD = ".held"
private const val BESIDE = ".beside"
private const val TEMPORARY = ".tmp"
private const val TRIED = 1
private const val ALERTED = 2
private const val STORED = 4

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
            val inFiles = heldPaths().orEmpty().mapNotNull { runCatching { read(it) }.getOrNull() }
            val inReserve =
                reserve.entries().mapNotNull { runCatching { held(it.id, it.flags, it.payload) }.getOrNull() }
            // One in both places is listed once, with what the file says.
            (inFiles + inReserve).distinctBy { it.id }.sortedBy { it.message.arrivedAtMs }
        }.getOrDefault(emptyList())

    override fun isListWhole(): Boolean =
        runCatching {
            val paths = heldPaths()
            // One that has gone since it was listed holds nothing.
            reserve.isReadable() &&
                (paths != null || !folder.exists()) &&
                paths.orEmpty().all { file -> runCatching { read(file) }.isSuccess || !file.exists() }
        }.getOrDefault(false)

    private fun heldPaths() = folder.listFiles { file -> file.name.endsWith(HELD) }

    private fun read(file: File): HeldFile {
        val contents = readHeldText(file)
        return held(file.name.removeSuffix(HELD), contents.flags, contents.record)
    }

    override fun markStored(id: String): Boolean = mark(id, STORED, true)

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
        return HeldFile(
            id,
            record.message,
            isTried = flags and TRIED != 0,
            isAlerted = flags and ALERTED != 0,
            appVersion = record.appVersion,
            isStored = flags and STORED != 0,
        )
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
        val isFolderConfirmed = confirmFolder()
        val isWritten = runCatching { files.replace(file, heldText(0, record)) }.isSuccess
        val isConfirmed = isFolderConfirmed && isWritten
        // Before the other place is tried, so that the space is free.
        if (!isConfirmed) runCatching { files.delete(File(file.path + TEMPORARY)) }
        val isElsewhere = !isConfirmed && elsewhere()
        if (isElsewhere) runCatching { files.delete(file) }
        return isConfirmed || isElsewhere || file.exists()
    }

    /**
     * Makes the folder and puts its name on disk. Until that has worked once in this process it is tried again
     * for each new file, also for a folder that an earlier process made.
     */
    private fun confirmFolder(): Boolean =
        runCatching {
            val path = folder.absolutePath
            if (!folder.isDirectory) {
                confirmed.remove(path)
                folder.mkdirs()
            }
            if (path !in confirmed) {
                files.sync(files.folderOf(folder))
                confirmed.add(path)
            }
        }.isSuccess

    // Under the lock of delete, so that a mark never brings a deleted file back. A message may be in both places,
    // and both are marked: the file is what counts, and the other is what is left without it.
    private fun mark(
        id: String,
        flag: Int,
        on: Boolean,
    ): Boolean =
        synchronized(lock) {
            val isInReserve = runCatching { reserve.setFlag(id, flag, on) }.getOrDefault(false)
            runCatching {
                val file = fileOf(id)
                if (!file.exists()) return@runCatching isInReserve
                val contents = readHeldText(file)
                val flags = if (on) contents.flags or flag else contents.flags and flag.inv()
                runCatching { files.replace(file, heldText(flags, contents.record)) }
                    .onFailure { files.delete(File(file.path + TEMPORARY)) }
                    .isSuccess
            }.getOrDefault(isInReserve)
        }

    private companion object {
        /** One for the process: every instance writes the same files. */
        val lock = Any()

        /** Folders whose names are known to be on disk. */
        val confirmed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
