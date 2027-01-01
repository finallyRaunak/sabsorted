// What a draft or a send has attached: a private copy, its type as its bytes show it, and the name it came with.

package com.itoolverse.sabsorted.messaging.mms

import java.util.Locale

private const val FIELD = '\t'
private const val LINE = "\n"
private const val HEAD_BYTES = 64
private const val FIELDS = 4
private const val PLACE = "place"

internal const val ATTACHMENT_PREFIX = "a"

/** [file] is our copy, [label] the name it was picked with, without any path, and may be empty. */
class Attachment(
    val file: String,
    val type: String,
    val label: String,
    val mayHoldPlace: Boolean = false,
) {
    /** A picture that is made smaller, and written anew without its data. A moving one is left as it is. */
    val isStill get() = type.startsWith("image/") && type !in MOVING

    internal fun line() = "$file$FIELD$type$FIELD${if (mayHoldPlace) PLACE else ""}$FIELD$label"

    override fun toString() = "Attachment(content hidden)"
}

private val MOVING = setOf("image/gif", "image/webp-animated")

/** A picture by what it says of itself, in a format not told by its bytes. It is decoded or refused. */
private const val SOME_PICTURE = "image/x-unknown"

/** As `attachment_files` holds them: one to a line. */
internal fun attachmentsOf(stored: String?): List<Attachment> =
    stored.orEmpty().split(LINE).mapNotNull { line ->
        val fields = line.split(FIELD, limit = FIELDS)
        if (fields.size != FIELDS) return@mapNotNull null
        val (file, type, place) = fields
        Attachment(file, type, label = fields.last(), mayHoldPlace = place == PLACE)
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
private const val BRAND_BYTES = 4
private const val OCTET = 0xFF
private const val COMPATIBLE_AT = 16
private const val ANIMATION = 0x02

private val HEIC_BRANDS = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "heif", "mif1", "msf1")
private val AVIF_BRANDS = setOf("avif", "avis")

/** The bytes a format starts with, [mark] at [at]. */
private fun ByteArray.has(
    at: Int,
    mark: String,
) = size >= at + mark.length && mark.indices.all { this[at + it] == mark[it].code.toByte() }

/**
 * The type by the first bytes of the file, which do not lie as a name or a claim can. A claim to be a picture is
 * kept where the bytes show nothing else, so that such a file is decoded and written anew, or refused.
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
        head.has(0, "II*\u0000") || head.has(0, "MM\u0000*") -> "image/tiff"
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

// The brand a file names first, then those it says it can also be read as, to the end of that first box.
private fun boxedType(head: ByteArray): String? {
    val end =
        minOf(
            head.size,
            head.take(BRAND_BYTES).fold(0) { all, byte ->
                (all shl Byte.SIZE_BITS) or
                    (byte.toInt() and OCTET)
            },
        )
    val brands = listOf(BRAND_AT) + (COMPATIBLE_AT..end - BRAND_BYTES step BRAND_BYTES)

    fun isAny(of: Set<String>) = brands.any { at -> of.any { head.has(at, it) } }

    return when {
        isAny(AVIF_BRANDS) -> "image/avif"
        isAny(HEIC_BRANDS) -> "image/heic"
        else -> null
    }
}

private fun claimedType(claimed: String?): String {
    val type = claimed?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    val isUsable = type != null && PLAIN_TYPE.matches(type) && type !in NOT_AS_FILE
    return when {
        !isUsable -> OF_NO_TYPE

        // Its bytes are not those of a picture that moves, so it is not let through as one.
        type in MOVING -> SOME_PICTURE

        else -> type
    }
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
