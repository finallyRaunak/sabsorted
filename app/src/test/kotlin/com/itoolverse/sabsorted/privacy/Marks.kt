// The made-up marks, how they are recognised in whole or in part, and the errors that are forced with them.

package com.itoolverse.sabsorted.privacy

import androidx.sqlite.SQLiteException
import java.io.IOException
import java.util.Base64
import java.util.Collections
import java.util.IdentityHashMap

// Words and digits that nothing else writes, so that any four characters of them are known again.
private const val TEXT_WORD = "zqxjvkwq"
private const val NAME_WORD = "xjqzvwkx"
private const val DIGITS = "15558374926"
internal const val MARK_CODE = "739184"
internal const val MARK_NUMBER = "+$DIGITS"
internal const val MARK_NAME = "Xjqzvwkx Made-up"
internal const val MARK_TEXT = "$TEXT_WORD made-up"
internal const val MARK_OTP = "$MARK_CODE is your OTP for $MARK_TEXT"
internal const val MARK_ALL = "$MARK_TEXT $MARK_NUMBER $MARK_NAME $MARK_CODE"

private const val PIECE = 4

/** What is searched for: every four characters in a row. */
internal enum class Mark(
    whole: String,
) {
    TEXT(TEXT_WORD),
    NUMBER(DIGITS),
    NAME(NAME_WORD),
    CODE(MARK_CODE),
    ;

    val pieces = whole.windowed(PIECE)
}

internal val EVERY_MARK = Mark.entries.toSet()

// A random id, key or print, which may hold any four characters by chance: a UUID, a print in hex, a key or a
// keyed hash of 32 bytes in base 64, what a default toString says of an object, and a random number. No mark is
// written so.
private val RANDOM =
    Regex(
        listOf(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
            "(?=[0-9]*[a-f])[0-9a-f]{32,}",
            "(?<![A-Za-z0-9+/])[A-Za-z0-9+/]{43}=(?![A-Za-z0-9+/=])",
            "@[0-9a-f]{1,8}(?![0-9a-f])",
            "\\d{16,}",
        ).joinToString("|"),
    )

// As written, in capitals or as a name: a random key in base 64 does not then spell a piece by chance.
private fun String.asWritten() = listOf(this, uppercase(), replaceFirstChar(Char::uppercase))

internal fun marksIn(value: String): Set<Mark> {
    // A long number that holds the whole marked one is that one joined to another, as to a date.
    val said = RANDOM.replace(value) { if (DIGITS in it.value) it.value else "-" }
    return Mark.entries.filterTo(mutableSetOf()) { mark ->
        mark.pieces.any { piece -> piece.asWritten().any(said::contains) }
    }
}

private val BASE_64 = Regex("[A-Za-z0-9+/]{8,}={0,2}")

// Text as it is written here: a byte to a character, or two, which may begin on either byte.
private fun views(bytes: ByteArray) =
    String(bytes, Charsets.UTF_8) + " " + String(bytes, Charsets.UTF_16BE) + " " +
        String(bytes, 1.coerceAtMost(bytes.size), (bytes.size - 1).coerceAtLeast(0), Charsets.UTF_16BE)

/** [bytes] as each way of writing reads them, and what is in base 64, as a held file is, once more decoded. */
internal fun readable(bytes: ByteArray): String =
    views(bytes) +
        String(bytes, Charsets.UTF_8)
            .lineSequence()
            .filter { BASE_64.matches(it) }
            .joinToString("\n") { line -> runCatching { views(Base64.getDecoder().decode(line)) }.getOrDefault("") }

/** The errors that the tests made, by which they are told from any that the app makes. */
private val forced: MutableSet<Throwable> =
    Collections.synchronizedSet(Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>()))

internal fun <T : Throwable> forced(error: T): T = error.also { forced += it }

/** An error as Android may throw one: what it says quotes the message. */
internal val FAULTS: List<() -> Throwable> =
    listOf(
        { forced(SQLiteException(MARK_ALL)) },
        { forced(IOException(MARK_ALL)) },
    )

/** One that a test made, or the copy that coroutines make of one to show where it was thrown. */
private fun isMade(error: Throwable): Boolean {
    val cause = error.cause
    return error in forced ||
        (cause != null && cause in forced && cause.javaClass == error.javaClass && cause.message == error.message)
}

private fun chain(error: Throwable): List<Throwable> {
    val seen = mutableListOf<Throwable>()

    fun add(one: Throwable) {
        if (seen.any { it === one }) return
        seen += one
        one.cause?.let(::add)
        one.suppressed.forEach(::add)
    }
    add(error)
    return seen
}

/** Whether a forced error is what [error] is, or what caused it. */
internal fun isForced(error: Throwable): Boolean = chain(error).any(::isMade)

/** What [error], its causes and the suppressed ones say, apart from the errors that the tests made. */
internal fun saidByApp(error: Throwable): String =
    chain(error).filterNot(::isMade).joinToString("\n") { "$it ${it.localizedMessage}" }

/** Fails the [at]th call that it is told of, counted from 0, and no other. */
internal class Trip(
    private val at: Int,
    private val fault: () -> Throwable,
) {
    private var count = 0
    var isArmed = true
    var isHit = false
        private set

    /**
     * Counts from 0 again, so that each part of a long path has a call that fails in the same run: far fewer runs,
     * each with several failures.
     */
    fun nextPart() {
        count = 0
    }

    /** True for the call that is to fail, where failing is not a throw. */
    fun fires(): Boolean = (isArmed && count++ == at).also { if (it) isHit = true }

    fun step() {
        if (fires()) throw fault()
    }
}
