// What a draft or a send has attached: a private copy, its type as its bytes show it, and the name it came with.

package com.itoolverse.sabsorted.messaging.mms

import java.util.Locale

private const val FIELD = '\t'
private const val LINE = "\n"
private const val HEAD_BYTES = 32
private const val FIELDS = 3

internal const val ATTACHMENT_PREFIX = "a"

/** [file] is our copy, [label] the name it was picked with, without any path, and may be empty. */
class Attachment(
    val file: String,
    val type: String,
    val label: String,
) {
    /** A picture that is made smaller, and written anew without its data. A moving one is left as it is. */
    val isStill get() = type in STILLS

    internal fun line() = "$file$FIELD$type$FIELD$label"

    override fun toString() = "Attachment(content hidden)"
}

private val STILLS = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/avif", "image/bmp")

/** As `attachment_files` holds them: one to a line. */
internal fun attachmentsOf(stored: String?): List<Attachment> =
    stored.orEmpty().split(LINE).mapNotNull { line ->
        val fields = line.split(FIELD, limit = FIELDS)
        if (fields.size == FIELDS) Attachment(fields[0], fields[1], fields[2]) else null
    }

internal fun storedAttachments(all: List<Attachment>): String? = all.joinToString(LINE) { it.line() }.ifEmpty { null }

private val PLAIN_TYPE = Regex("[a-z0-9.+-]{1,60}/[a-z0-9.+-]{1,80}")

/*
 * Android keeps these as text of the message, or renames their file, so an attached file of such a type goes as
 * bytes of no type.
 */
private val NOT_AS_FILE =
    setOf("text/plain", "text/html", "application/smil", "application/vnd.oma.drm.message")

private const val OF_NO_TYPE = "application/octet-stream"

// Where in the first bytes the marks of the boxed formats stand.
private const val BOX_AT = 4
private const val WEBP_AT = 8
private const val BRAND_AT = 8
private const val CHUNK_AT = 12
private const val FLAGS_AT = 20
private const val ANIMATION = 0x02

private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis", "mif1")

/** The bytes a format starts with, [mark] at [at]. */
private fun ByteArray.has(
    at: Int,
    mark: String,
) = size >= at + mark.length && mark.indices.all { this[at + it] == mark[it].code.toByte() }

/**
 * The type by the first bytes of the file, which do not lie as a name or a claim can. A claim to be a picture
 * that the bytes do not bear out is dropped.
 */
internal fun typeOf(
    head: ByteArray,
    claimed: String?,
): String = pictureType(head, claimed) ?: claimedType(claimed)

private fun pictureType(
    head: ByteArray,
    claimed: String?,
): String? =
    when {
        head.has(0, "\u00FF\u00D8\u00FF") -> "image/jpeg"
        head.has(0, "\u0089PNG") -> "image/png"
        head.has(0, "GIF8") -> "image/gif"
        head.has(0, "BM") && claimed?.startsWith("image/") == true -> "image/bmp"
        head.has(0, "RIFF") && head.has(WEBP_AT, "WEBP") -> webpType(head)
        head.has(BOX_AT, "ftyp") -> boxedType(head)
        else -> null
    }

private fun webpType(head: ByteArray): String {
    // The flag of an animation in the extended header: such a one is kept as it is.
    val isMoving =
        head.has(CHUNK_AT, "VP8X") && head.size > FLAGS_AT && head[FLAGS_AT].toInt() and ANIMATION != 0
    return if (isMoving) "image/webp-animated" else "image/webp"
}

private fun boxedType(head: ByteArray): String? =
    when {
        HEIC_BRANDS.any { head.has(BRAND_AT, it) } -> "image/heic"
        head.has(BRAND_AT, "avif") -> "image/avif"
        else -> null
    }

private fun claimedType(claimed: String?): String {
    val type = claimed?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    val isUsable = type != null && PLAIN_TYPE.matches(type) && type !in NOT_AS_FILE && !type.startsWith("image/")
    return if (isUsable) type else OF_NO_TYPE
}

internal fun headOf(
    files: SendFiles,
    name: String,
): ByteArray =
    runCatching {
        files.file(name).inputStream().use { stream ->
            val head = ByteArray(HEAD_BYTES)
            val read = stream.read(head)
            head.copyOf(read.coerceAtLeast(0))
        }
    }.getOrDefault(ByteArray(0))

/** The type a moving WebP is sent as. */
internal fun sentType(type: String) = if (type == "image/webp-animated") "image/webp" else type
