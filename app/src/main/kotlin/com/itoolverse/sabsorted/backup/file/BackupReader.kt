package com.itoolverse.sabsorted.backup.file

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.security.MessageDigest

/**
 * Reads a backup. A file is a stranger's: it is held to every limit, at most one record is held at a time, and it
 * is whole only when [read] returns [ReadEnd.Complete]. It blocks, so it is called off the main thread.
 *
 * Everything it throws of its own is a [BackupFileException], with no cause. Damage after the header ends the
 * reading with [ReadEnd.Damaged] instead: what was handed on until then came from proved segments.
 */
class BackupReader internal constructor(
    private val keys: KeyMaker,
    private val limits: FormatLimits,
) {
    constructor(keys: KeyMaker = Argon2KeyMaker()) : this(keys, FormatLimits())

    internal constructor(limits: FormatLimits) : this(Argon2KeyMaker(), limits)

    fun header(input: InputStream): BackupHeader = headerOf(Source(input))

    /** The key of a protected file, or null for one without a passphrase. Refuses a wrong one. */
    fun keyOf(
        header: BackupHeader,
        unlock: Unlock,
    ): BackupKey? {
        val settings = header.settings ?: return null
        val key =
            when (unlock) {
                Unlock.None -> refuse(FileProblem.WRONG_PASSPHRASE_OR_DAMAGED)
                is Unlock.Key -> unlock.key
                is Unlock.Passphrase -> derived(header, settings, unlock)
            }
        if (!opens(key.bytes, header)) refuse(FileProblem.WRONG_PASSPHRASE_OR_DAMAGED)
        return key
    }

    /** [each] gets one record at a time, END only once the whole file is proved. What it throws comes out. */
    suspend fun read(
        open: () -> InputStream,
        unlock: Unlock,
        each: suspend (BackupRecord) -> Unit,
    ): ReadEnd = read(open, unlock, null, each)

    /** The file as it is now, for a restore. [RecordSource.each] refuses another file found in its place. */
    fun source(
        open: () -> InputStream,
        unlock: Unlock,
    ): RecordSource {
        val id = opened(open).use { headerOf(it).hash }
        return object : RecordSource {
            override val id = id

            override suspend fun each(take: suspend (BackupRecord) -> Unit) = read(open, unlock, id, take)
        }
    }

    private suspend fun read(
        open: () -> InputStream,
        unlock: Unlock,
        expected: ByteArray?,
        each: suspend (BackupRecord) -> Unit,
    ): ReadEnd =
        opened(open).use { source ->
            val header = headerOf(source)
            if (expected != null && !header.hash.contentEquals(expected)) refuse(FileProblem.UNREADABLE)
            val key = keyOf(header, unlock)?.bytes ?: header.salt
            if (!opens(key, header)) refuse(FileProblem.DAMAGED)
            val cipherText = SequenceInputStream(ByteArrayInputStream(header.after), source)
            val plain = backupCipher(key, limits.segmentBytes).newDecryptingStream(cipherText, header.bytes)
            OneMemberGzip(plain).use { handOn(Records(it, limits), source, each) }
        }

    private suspend fun handOn(
        records: Records,
        source: Source,
        each: suspend (BackupRecord) -> Unit,
    ): ReadEnd {
        while (true) {
            currentCoroutineContext().ensureActive()
            // Only the reading is inside: what [each] throws is not damage.
            val record =
                try {
                    records.next()
                } catch (refused: BackupFileException) {
                    throw refused
                } catch (
                    // Tink, the inflater and the JSON reader each fail in their own way, all of which mean one thing.
                    @Suppress("TooGenericExceptionCaught", "SwallowedException") failed: Exception,
                ) {
                    if (source.failed) refuse(FileProblem.UNREADABLE)
                    return ReadEnd.Damaged(records.messages, records.skipped())
                }
            each(record)
            if (record is BackupRecord.End) return ReadEnd.Complete(record.messages, records.skipped())
        }
    }

    private fun derived(
        header: BackupHeader,
        settings: Argon2Settings,
        unlock: Unlock.Passphrase,
    ): BackupKey =
        unlock.derived?.takeIf { it.settings == settings && it.salt.contentEquals(header.salt) }
            ?: keys.derive(unlock.chars, header.salt, settings).also { unlock.derived = it }

    private fun opens(
        key: ByteArray,
        header: BackupHeader,
    ) = MessageDigest.isEqual(keyCheck(key), header.keyCheck)

    private fun opened(open: () -> InputStream): Source =
        Source(runCatching(open).getOrElse { refuse(FileProblem.UNREADABLE) })

    private fun headerOf(source: Source): BackupHeader =
        try {
            readHeader(source)
        } catch (refused: BackupFileException) {
            throw refused
        } catch (
            @Suppress("TooGenericExceptionCaught", "SwallowedException") failed: Exception,
        ) {
            refuse(FileProblem.UNREADABLE)
        }
}

/** Remembers that the storage itself failed, which the layers above report like damage. */
private class Source(
    input: InputStream,
) : FilterInputStream(input) {
    var failed = false
        private set

    override fun read(): Int = noting { super.read() }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int = noting { super.read(b, off, len) }

    override fun close() {
        // A stream that cannot be closed has already given what it gave.
        runCatching { super.close() }
    }

    private fun noting(read: () -> Int): Int {
        var done = false
        try {
            return read().also { done = true }
        } finally {
            if (!done) failed = true
        }
    }
}

/** The records of the unpacked stream, each checked against the rules of a file before it is handed on. */
private class Records(
    input: InputStream,
    private val limits: FormatLimits,
) {
    private val data = DataInputStream(input)
    private val due = PartsDue()
    private val counts = sortedMapOf<Int, Int>()
    private var seen = 0
    private var unknown = 0

    /** Whole messages so far: a picture message counts once its last chunk is there. */
    var messages = 0
        private set

    fun skipped(): Map<SkipReason, Int> = if (unknown == 0) emptyMap() else mapOf(SkipReason.UNKNOWN_RECORD to unknown)

    /** The next record of a known type. END only when all of the file is as it says. */
    fun next(): BackupRecord {
        while (true) {
            val length = data.readInt()
            val type = data.readUnsignedByte()
            if (++seen > limits.maxRecords) refuse(FileProblem.OVER_LIMIT)
            val limit = if (type == RecordType.CHUNK.code) CHUNK_PREFIX + CHUNK_BYTES else MAX_JSON_BYTES
            // Before any memory is taken for it.
            if (length !in 0..limit) refuse(FileProblem.OVER_LIMIT)
            val record = decodeRecord(type, ByteArray(length).also(data::readFully))
            if ((seen == 1) != (record is BackupRecord.Manifest)) broken()
            take(record)
            if (record is BackupRecord.End) {
                checkEnd(record)
                return record
            }
            counts.merge(type, 1, Int::plus)
            if (record != null) return record
        }
    }

    private fun take(record: BackupRecord?) {
        when (record) {
            is BackupRecord.Chunk -> {
                due.take(record)
                if (!due.isDue) messages++
            }

            is BackupRecord.Mms -> {
                due.start(record)
                if (!due.isDue) messages++
            }

            else -> {
                due.end()
                if (record is BackupRecord.Sms) messages++
                if (record == null) unknown++
            }
        }
    }

    /** The counts are right, and nothing follows: reading on proves the last segment too. */
    private fun checkEnd(end: BackupRecord.End) {
        val stated = counts.mapKeys { it.key.toString() }
        if (end.counts != stated || end.messages != messages || data.read() >= 0) broken()
    }
}
