package com.itoolverse.sabsorted.backup.file

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.CharBuffer
import java.text.Normalizer

private const val MIN_PASSPHRASE = 8
private const val MAX_HINT_CHARS = 100
internal const val MAX_HINT_BYTES = 400

/** What a derivation takes beside its own memory. With 64 MiB it then needs a limit of 80 MB, as was measured. */
private const val HEADROOM_BYTES = 16L * 1024 * 1024
private const val KIB = 1024L

data class Argon2Settings(
    val memoryKib: Int,
    val iterations: Int,
    val lanes: Int,
) {
    companion object {
        /** The second recommended setting of RFC 9106. */
        val DEFAULT = Argon2Settings(memoryKib = 65_536, iterations = 3, lanes = 4)
    }
}

/** A key derived from a passphrase, with what it was derived from. Never a data class: nothing may print it. */
class BackupKey(
    val salt: ByteArray,
    val settings: Argon2Settings,
    val bytes: ByteArray,
)

/** How the next file is made. */
sealed interface Protection {
    /** No passphrase: a new key for every file, kept in its header. Anybody with the file can read it. */
    data object None : Protection

    class Passphrase(
        val key: BackupKey,
        val hint: String?,
    ) : Protection
}

/** What opens a file. A file without a passphrase opens with any of them. */
sealed interface Unlock {
    data object None : Unlock

    /**
     * Opens any number of files, with any salts: the derived key of each is kept. It holds its own copy of [chars],
     * so the caller clears that array itself, and calls [clear] when no more files are to be opened.
     */
    class Passphrase(
        chars: CharArray,
    ) : Unlock,
        AutoCloseable {
        private val typed = chars.copyOf()
        private val derived = mutableListOf<BackupKey>()
        private var cleared = false

        /** A copy of the key for a file with [salt], which [clear] does not reach. */
        internal fun keyFor(
            salt: ByteArray,
            settings: Argon2Settings,
            keys: KeyMaker,
        ): BackupKey {
            // Using a cleared one is a mistake in the code, and must not look like a wrong passphrase.
            val chars =
                synchronized(derived) {
                    check(!cleared)
                    derived.find { it.settings == settings && it.salt.contentEquals(salt) }?.let { return it.copy() }
                    typed.copyOf()
                }
            // Takes seconds, so [clear] does not wait for it, and may have come meanwhile.
            val key = keys.derive(chars, salt, settings)
            return synchronized(derived) {
                if (cleared) key.bytes.fill(0)
                check(!cleared)
                derived.add(key)
                key.copy()
            }
        }

        private fun BackupKey.copy() = BackupKey(salt.copyOf(), settings, bytes.copyOf())

        fun clear() =
            synchronized(derived) {
                cleared = true
                typed.fill('\u0000')
                derived.forEach { it.bytes.fill(0) }
                derived.clear()
            }

        /** For tests: nothing of the passphrase or of a key is held. */
        internal fun isEmpty() = derived.isEmpty() && typed.all { it == '\u0000' }

        override fun close() = clear()
    }

    class Key(
        val key: BackupKey,
    ) : Unlock
}

interface KeyMaker {
    /** Whether this phone has room to set a passphrase. */
    val canDerive: Boolean

    /**
     * Argon2id, version 0x13, of the NFC form of [passphrase] as UTF-8. Clears [passphrase], however it ends.
     * Throws [BackupFileException] with [FileProblem.TOO_LITTLE_MEMORY], and never takes a weaker setting.
     */
    fun derive(
        passphrase: CharArray,
        salt: ByteArray,
        settings: Argon2Settings,
    ): BackupKey
}

class Argon2KeyMaker(
    private val maxMemory: () -> Long = { Runtime.getRuntime().maxMemory() },
) : KeyMaker {
    override val canDerive: Boolean get() = hasRoom(Argon2Settings.DEFAULT)

    override fun derive(
        passphrase: CharArray,
        salt: ByteArray,
        settings: Argon2Settings,
    ): BackupKey {
        var password: ByteArray? = null
        try {
            if (!hasRoom(settings)) refuse(FileProblem.TOO_LITTLE_MEMORY)
            password = utf8OfNfc(passphrase)
            return BackupKey(salt.copyOf(), settings, argon2(password, salt, settings))
        } catch (ignored: OutOfMemoryError) {
            // The limit left room but the memory was in use. The one large block is gone with the generator.
            refuse(FileProblem.TOO_LITTLE_MEMORY)
        } finally {
            passphrase.fill('\u0000')
            password?.fill(0)
        }
    }

    private fun hasRoom(settings: Argon2Settings) = settings.memoryKib * KIB + HEADROOM_BYTES <= maxMemory()

    private fun argon2(
        password: ByteArray,
        salt: ByteArray,
        settings: Argon2Settings,
    ): ByteArray {
        val parameters =
            Argon2Parameters
                .Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withMemoryAsKB(settings.memoryKib)
                .withIterations(settings.iterations)
                .withParallelism(settings.lanes)
                .withSalt(salt)
                .build()
        val key = ByteArray(KEY_BYTES)
        Argon2BytesGenerator().apply { init(parameters) }.generateBytes(password, key)
        return key
    }
}

/** No String is made unless the text has to be changed to its NFC form, as a String cannot be cleared. */
private fun nfc(chars: CharArray): CharArray {
    val text = CharBuffer.wrap(chars)
    return if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) {
        chars.copyOf()
    } else {
        Normalizer.normalize(text, Normalizer.Form.NFC).toCharArray()
    }
}

private fun utf8OfNfc(chars: CharArray): ByteArray {
    val normal = nfc(chars)
    val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(normal))
    val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
    normal.fill('\u0000')
    if (encoded.hasArray()) encoded.array().fill(0)
    return bytes
}

enum class PassphraseProblem { TOO_SHORT, NOT_EQUAL, HINT_TELLS, HINT_TOO_LONG }

/** Null when [typed] may be the new passphrase and [hint] its hint. Clears neither. */
fun checkPassphrase(
    typed: CharArray,
    again: CharArray,
    hint: String?,
): PassphraseProblem? {
    val first = nfc(typed)
    val second = nfc(again)
    val problem =
        when {
            Character.codePointCount(first, 0, first.size) < MIN_PASSPHRASE -> PassphraseProblem.TOO_SHORT
            !first.contentEquals(second) -> PassphraseProblem.NOT_EQUAL
            hint == null -> null
            isTooLong(hint) -> PassphraseProblem.HINT_TOO_LONG
            tells(hint, first) -> PassphraseProblem.HINT_TELLS
            else -> null
        }
    first.fill('\u0000')
    second.fill('\u0000')
    return problem
}

private fun isTooLong(hint: String) =
    hint.codePointCount(0, hint.length) > MAX_HINT_CHARS || hint.toByteArray().size > MAX_HINT_BYTES

private fun tells(
    hint: String,
    passphrase: CharArray,
) = Normalizer.normalize(hint, Normalizer.Form.NFC).contains(CharBuffer.wrap(passphrase), ignoreCase = true)
