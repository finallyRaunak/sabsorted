package com.itoolverse.sabsorted.backup.xml

private const val BUFFER = 8 * 1024
private const val QUAD = 4
private const val BITS = 6
private const val BYTE = 8
private const val PAD_FROM = 2
private const val NOTHING = "null"
private const val LETTERS = 26
private const val FIRST_DIGIT = 2 * LETTERS
private const val PLUS = 62
private const val SLASH = 63

private fun digit(char: Char): Int =
    when (char) {
        in 'A'..'Z' -> char - 'A'
        in 'a'..'z' -> char - 'a' + LETTERS
        in '0'..'9' -> char - '0' + FIRST_DIGIT
        '+' -> PLUS
        '/' -> SLASH
        else -> -1
    }

/**
 * Decodes Base64 as it arrives, into [scratch] while the content is at most [max] bytes. Without a [scratch] it
 * only checks and counts.
 */
internal class Base64Sink(
    private val scratch: Scratch?,
    private val max: Int,
) : ValueSink {
    val offset = scratch?.length ?: 0

    var size = 0L
        private set

    private val out = if (scratch == null) null else ByteArray(BUFFER)
    private var held = 0
    private var bits = 0
    private var inQuad = 0
    private var padding = 0
    private var bad = false
    private var seen = 0
    private var spellsNothing = true
    private var tooLong = false

    override fun tooLong() {
        tooLong = true
    }

    override fun add(
        char: Char,
        plain: Boolean,
    ) {
        spellsNothing = spellsNothing && plain && seen < NOTHING.length && NOTHING[seen] == char
        seen++
        when {
            char == ' ' || char == '\n' || char == '\t' || char == '\r' -> Unit
            char == '=' -> pad()
            padding > 0 || digit(char) < 0 -> bad = true
            else -> take(digit(char))
        }
    }

    private fun take(digit: Int) {
        bits = (bits shl BITS) or digit
        inQuad++
        // Every digit after the first of four completes one byte.
        if (inQuad > 1) emit(bits shr (BITS * inQuad - BYTE * (inQuad - 1)))
        if (inQuad == QUAD) {
            inQuad = 0
            bits = 0
        }
    }

    private fun pad() {
        padding++
        if (inQuad < PAD_FROM || inQuad + padding > QUAD) bad = true
    }

    private fun emit(byte: Int) {
        size++
        if (out == null || bad || size > max) return
        out[held++] = byte.toByte()
        if (held == out.size) flush()
    }

    private fun flush() {
        if (out != null && held > 0) scratch?.append(out, held)
        held = 0
    }

    /** Called when the value has ended. */
    fun result(): Data {
        flush()
        val whole = if (padding == 0) inQuad == 0 else inQuad + padding == QUAD
        val data =
            when {
                seen == NOTHING.length && spellsNothing -> Data.Absent
                bad || !whole -> Data.Bad
                else -> Data.Good(offset, size, fits = size <= max && !tooLong)
            }
        if (data !is Data.Good || !data.fits) scratch?.rewind(offset)
        return data
    }
}

internal sealed interface Data {
    data object Absent : Data

    data object Bad : Data

    class Good(
        val offset: Long,
        val size: Long,
        /** Small enough to be taken. */
        val fits: Boolean,
    ) : Data
}
