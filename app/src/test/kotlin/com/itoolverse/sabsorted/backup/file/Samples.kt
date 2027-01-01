package com.itoolverse.sabsorted.backup.file

import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream

/** Small settings, so that a test does not wait for Argon2. */
internal val QUICK = Argon2Settings(memoryKib = 32, iterations = 1, lanes = 4)
internal const val PASSPHRASE = "made up passphrase"
internal const val CREATED = 1_798_459_200_000L
internal val SMALL = FormatLimits(segmentBytes = 128)

internal fun quickKey(passphrase: String = PASSPHRASE): BackupKey =
    Argon2KeyMaker().derive(passphrase.toCharArray(), ByteArray(16) { it.toByte() }, QUICK)

internal fun protections() = listOf(Protection.None, Protection.Passphrase(quickKey(), "made up hint"))

internal val PICTURE = ByteArray(9) { (it * 7).toByte() }

/** Every type of record, in the order of a file. [End] is the writer's own. */
internal fun records(picture: ByteArray = PICTURE): List<BackupRecord> =
    listOf(
        BackupRecord.Manifest(CREATED, "1.0.0", ruleVersion = 1, recipe = 1),
        BackupRecord.Sms(
            1,
            "+915550000001",
            "See you at six \uD83D\uDE00",
            1_798_455_600_123,
            box = FileBox.INBOX,
            read = true,
        ),
        BackupRecord.Mms(
            n = 2,
            addresses = listOf(FileParty("from", "+915550000002"), FileParty("to", "+445550000003")),
            date = 1_798_455_660_000,
            box = FileBox.INBOX,
            read = false,
            subject = "Photo",
            parts =
                listOf(
                    FilePart(0, "text/plain", text = "The garden"),
                    FilePart(1, "image/jpeg", name = "garden.jpg", size = picture.size.toLong()),
                    FilePart(2, "video/mp4", size = 40_000_000, leftOut = true),
                ),
        ),
    ) + chunksOf(2, 1, picture) +
        listOf(
            BackupRecord.Sms(
                3,
                body = "",
                date = 5,
                box = FileBox.FAILED,
                read = true,
                sendState = FileSendState.UNKNOWN,
            ),
            BackupRecord.MessageNote(n = 1, starredAt = 1_798_456_000_000, decidedAt = 1_798_456_000_000),
            BackupRecord.ChatNote("p:+915550000001", pinnedAt = 6),
            BackupRecord.SenderNote("p:+915550000004", "blocked", createdAt = 7),
            BackupRecord.CorrectionNote("h:MADEUP", "offers", createdAt = 8, removedAt = 9),
            BackupRecord.SpamNote("word", "made up prize", createdAt = 10),
            BackupRecord.Settings(mapOf("theme" to "dark")),
        )

internal fun chunksOf(
    n: Int,
    part: Int,
    bytes: ByteArray,
): List<BackupRecord> =
    bytes.asList().chunked(CHUNK_BYTES).mapIndexed { index, piece ->
        BackupRecord.Chunk(n, part, index, piece.toByteArray())
    }

internal fun file(
    protection: Protection = Protection.None,
    records: List<BackupRecord> = records(),
    limits: FormatLimits = FormatLimits(),
): ByteArray {
    val out = ByteArrayOutputStream()
    BackupWriter(out, protection, CREATED, "1.0.0", limits).use { writer ->
        records.forEach(writer::write)
        writer.finish()
    }
    return out.toByteArray()
}

/** A record as text, to compare: none of them is a data class. */
internal fun shape(record: BackupRecord): String {
    val (type, payload) = encodeRecord(record)
    return "$type " + if (record is BackupRecord.Chunk) payload.joinToString(",") else payload.decodeToString()
}

internal class Reading(
    val records: List<BackupRecord>,
    val end: ReadEnd,
)

internal fun read(
    bytes: ByteArray,
    unlock: Unlock = Unlock.Passphrase(PASSPHRASE.toCharArray()),
    limits: FormatLimits = FormatLimits(),
): Reading {
    val records = mutableListOf<BackupRecord>()
    val end =
        runBlocking { BackupReader(limits = limits).read({ ByteArrayInputStream(bytes) }, unlock) { records += it } }
    return Reading(records, end)
}

/** One record as it stands in a file, whether or not a writer would write it. */
internal fun raw(
    type: Int,
    payload: ByteArray,
    length: Int = payload.size,
): ByteArray {
    val out = ByteArrayOutputStream()
    DataOutputStream(out).apply {
        writeInt(length)
        writeByte(type)
        write(payload)
    }
    return out.toByteArray()
}

internal fun raw(
    type: Int,
    json: String,
) = raw(type, json.toByteArray())

internal fun gzip(plain: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { it.write(plain) }
    return out.toByteArray()
}

/** A file without a passphrase around any [compressed] bytes, authenticated like a real one. */
internal fun sealed(
    compressed: ByteArray,
    limits: FormatLimits = FormatLimits(),
): ByteArray {
    val key = ByteArray(KEY_BYTES) { 3 }
    val header =
        encodeHeader(settings = null, salt = key, createdAt = CREATED, appVersion = "1.0.0", hint = null, key = key)
    val out = ByteArrayOutputStream()
    out.write(header)
    backupCipher(key, limits.segmentBytes).newEncryptingStream(out, header).use { it.write(compressed) }
    return out.toByteArray()
}

internal const val MANIFEST = """{"created_at":1,"app_version":"1.0.0","rule_version":1,"recipe":1}"""

/** A whole file of [body] records between a manifest and an END that counts them right, unless told otherwise. */
internal fun forged(
    body: ByteArray,
    messages: Int = countsOf(body).let { (it[2] ?: 0) + (it[3] ?: 0) },
    counts: String = countsOf(body).entries.joinToString(",") { "\"${it.key}\":${it.value}" },
): ByteArray = sealed(gzip(raw(1, MANIFEST) + body + raw(11, """{"messages":$messages,"counts":{$counts}}""")))

private fun countsOf(body: ByteArray): Map<Int, Int> {
    val data = DataInputStream(body.inputStream())
    val counts = sortedMapOf(1 to 1)
    while (data.available() >= 5) {
        val length = data.readInt()
        counts.merge(data.readUnsignedByte(), 1, Int::plus)
        data.skipBytes(length)
    }
    return counts
}
