package com.itoolverse.sabsorted.backup.file

import com.itoolverse.sabsorted.backup.MOST_CHOICES
import com.itoolverse.sabsorted.backup.MOST_CHOICE_CHARS
import com.itoolverse.sabsorted.backup.restore.charsOf
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.GZIPOutputStream

/** What a finished file holds, to compare with what reading it back finds. [headerHash] is its id. */
class Written(
    val messages: Int,
    val records: Int,
    val headerHash: ByteArray,
    /** Rules, list entries and chats left out of the file, as a restore would not take them. */
    val choicesLeftOut: Int = 0,
)

/**
 * One backup into [out]: the header, then the Tink stream of the gzip of the records, streamed. The first record
 * is the manifest; [finish] writes END. A file closed without [finish] is refused by the reader.
 *
 * Once anything was refused or threw, nothing more is taken and there is no [finish]: what is in [out] is cut.
 *
 * Refuses with [BackupFileException]: OVER_LIMIT for what no reader would take, DAMAGED for chunks that do not
 * match their message, UNREADABLE for a part that cannot be read. A failure of [out] comes as it is.
 */
class BackupWriter internal constructor(
    private val out: OutputStream,
    protection: Protection,
    createdAt: Long,
    appVersion: String,
    private val limits: FormatLimits,
) : Closeable {
    constructor(out: OutputStream, protection: Protection, createdAt: Long, appVersion: String) :
        this(out, protection, createdAt, appVersion, FormatLimits())

    private val sink: Sink
    private val gzip: Gzip
    private val data: DataOutputStream
    private val due = PartsDue()
    private val choices = ChoiceRoom()
    private val counts = sortedMapOf<Int, Int>()
    private var records = 0
    private var finished = false
    private var spoilt = false

    init {
        val key = (protection as? Protection.Passphrase)?.key
        // Without a passphrase each file gets its own key, which its header then holds as the salt.
        val bytes = key?.bytes ?: ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val hint = (protection as? Protection.Passphrase)?.hint
        val header = encodeHeader(key?.settings, key?.salt ?: bytes, createdAt, appVersion, hint, bytes)
        sink = Sink(out, header.size + HASHED_AFTER_HEADER)
        sink.write(header)
        gzip = Gzip(backupCipher(bytes, limits.segmentBytes).newEncryptingStream(sink, header))
        data = DataOutputStream(gzip)
    }

    fun write(record: BackupRecord) =
        unlessSpoilt {
            check(record !is BackupRecord.End)
            // The manifest is first, and once.
            check((records == 0) == (record is BackupRecord.Manifest))
            checked {
                when (record) {
                    is BackupRecord.Chunk -> due.take(record)
                    is BackupRecord.OfMessage -> due.start(record)
                    else -> due.end()
                }
            }
            if (choices.holds(record)) return@unlessSpoilt
            choices.release().forEach(::place)
            if (record is BackupRecord.Settings) choices.count(record)
            place(record)
        }

    private fun place(record: BackupRecord) {
        // One place is kept for END.
        if (records + 1 >= limits.maxRecords) refuse(FileProblem.OVER_LIMIT)
        put(record)
    }

    /** The [size] bytes of part [index] of message [n], which was written last, cut into chunks. */
    fun part(
        n: Int,
        index: Int,
        size: Long,
        bytes: InputStream,
    ) = unlessSpoilt {
        if (size > 0 && !due.isAtStartOf(n, index, size)) refuse(FileProblem.DAMAGED)
        val piece = ByteArray(CHUNK_BYTES)
        var chunk = 0
        var left = size
        while (left > 0) {
            val count = readFrom(bytes, piece)
            if (count == 0 || count > left) refuse(FileProblem.DAMAGED)
            write(BackupRecord.Chunk(n, index, chunk++, piece.copyOf(count)))
            left -= count
        }
        if (readFrom(bytes, ByteArray(1)) != 0) refuse(FileProblem.DAMAGED)
    }

    /** Writes END and the last segment. [out] stays open, so that it can be flushed to disk before [close]. */
    fun finish(): Written =
        unlessSpoilt {
            check(records > 0)
            checked { due.end() }
            choices.release().forEach(::place)
            val messages = count(RecordType.SMS) + count(RecordType.MMS)
            put(BackupRecord.End(messages, counts.mapKeys { it.key.toString() }))
            gzip.close()
            finished = true
            Written(messages, records, sink.hash(), choices.leftOut)
        }

    override fun close() {
        if (!finished) gzip.abandon()
        finished = true
        out.close()
    }

    private fun <T> unlessSpoilt(work: () -> T): T {
        check(!finished && !spoilt)
        var done = false
        try {
            return work().also { done = true }
        } finally {
            if (!done) spoilt = true
        }
    }

    private fun count(type: RecordType) = counts[type.code] ?: 0

    private fun put(record: BackupRecord) {
        val (type, payload) = encodeRecord(record)
        if (record !is BackupRecord.Chunk && payload.size > MAX_JSON_BYTES) refuse(FileProblem.OVER_LIMIT)
        data.writeInt(payload.size)
        data.writeByte(type)
        data.write(payload)
        records++
        counts.merge(type, 1, Int::plus)
    }

    private fun checked(rule: () -> Unit) =
        try {
            rule()
        } catch (ignored: Broken) {
            refuse(FileProblem.DAMAGED)
        }

    /** Fills [into] as far as the part goes. Its failure says nothing of what it was. */
    private fun readFrom(
        bytes: InputStream,
        into: ByteArray,
    ): Int = runCatching { bytes.fill(into) }.getOrElse { refuse(FileProblem.UNREADABLE) }
}

// Room left for the settings, which come after the rules and must not be what a file has no room for.
private const val SETTINGS_ROOM = 256_000

private const val SENDER = 0
private const val RULE = 1
private const val CHAT = 2
private const val REMOVED = 3

/**
 * Holds the rules, list entries and chats until something else comes, and then gives those a restore takes, as they
 * stand. Where there is no room for all, senders go in first, then active rules, then chats, then removed ones.
 */
private class ChoiceRoom {
    private val held = mutableListOf<BackupRecord>()
    private val counts = HashMap<Class<*>, Int>()
    private var chars = 0L

    /** Those not written. */
    var leftOut = 0
        private set

    /** True when [record] is one of them, and is kept for [release]. */
    fun holds(record: BackupRecord): Boolean {
        val isChoice = rankOf(record) != null
        if (isChoice) held += record
        return isChoice
    }

    fun release(): List<BackupRecord> {
        val taken = BooleanArray(held.size)
        held.indices.sortedBy { rankOf(held[it]) }.forEach { taken[it] = takes(held[it]) }
        val out = held.filterIndexed { at, _ -> taken[at] }
        leftOut += held.size - out.size
        held.clear()
        return out
    }

    fun count(settings: BackupRecord.Settings) {
        // The run says why: a file without its settings is not one to keep quiet about.
        if (chars + charsOf(settings) > MOST_CHOICE_CHARS) refuse(FileProblem.OVER_LIMIT)
        chars += charsOf(settings)
    }

    // Lower goes in first. Null for a record that is not one of them.
    private fun rankOf(record: BackupRecord): Int? =
        when (record) {
            is BackupRecord.SenderNote -> if (record.removedAt == null) SENDER else REMOVED
            is BackupRecord.CorrectionNote -> if (record.removedAt == null) RULE else REMOVED
            is BackupRecord.SpamNote -> if (record.removedAt == null) RULE else REMOVED
            is BackupRecord.ChatNote -> CHAT
            else -> null
        }

    private fun takes(record: BackupRecord): Boolean {
        val count = counts[record.javaClass] ?: 0
        val isRoom = count < MOST_CHOICES && chars + charsOf(record) <= MOST_CHOICE_CHARS - SETTINGS_ROOM
        if (isRoom) {
            counts[record.javaClass] = count + 1
            chars += charsOf(record)
        }
        return isRoom
    }
}

/** Passes everything on, keeps the first [keep] bytes for the hash, and does not close what is under it. */
private class Sink(
    out: OutputStream,
    private val keep: Int,
) : FilterOutputStream(out) {
    private val first = ByteArrayOutputStream(keep)

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        out.write(b, off, len)
        first.write(b, off, minOf(len, keep - first.size()))
    }

    override fun close() = flush()

    fun hash(): ByteArray {
        val bytes = first.toByteArray()
        val header = bytes.size - HASHED_AFTER_HEADER
        return headerHash(bytes.copyOf(header), bytes.copyOfRange(header, bytes.size))
    }
}

private class Gzip(
    out: OutputStream,
) : GZIPOutputStream(out) {
    /** Frees the compressor and writes nothing more, so that the file stays without its end. */
    fun abandon() = def.end()
}
