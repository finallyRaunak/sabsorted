// What tells one backup file from another: the SHA-256 of all its bytes.

package com.itoolverse.sabsorted.backup.run

import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

private const val BUFFER_BYTES = 64 * 1024
private const val BYTE_MASK = 0xFF

/** Counts and digests all that is read through it. */
internal class DigestingStream(
    input: InputStream,
) : FilterInputStream(input) {
    private val sha = MessageDigest.getInstance("SHA-256")

    var length = 0L
        private set

    /** In hex, once the end was reached; null before that. */
    var digest: String? = null
        private set

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and BYTE_MASK
    }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int {
        val count = super.read(b, off, len)
        if (count > 0) {
            sha.update(b, off, count)
            length += count
        } else if (count < 0 && digest == null) {
            digest = sha.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
        return count
    }

    // What is skipped is part of the file too.
    override fun skip(n: Long): Long {
        val buffer = ByteArray(minOf(n.coerceAtLeast(0), BUFFER_BYTES.toLong()).toInt())
        return if (buffer.isEmpty()) 0 else read(buffer, 0, buffer.size).coerceAtLeast(0).toLong()
    }

    override fun markSupported() = false
}
