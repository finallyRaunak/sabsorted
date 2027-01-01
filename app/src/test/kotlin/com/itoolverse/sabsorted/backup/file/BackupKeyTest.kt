package com.itoolverse.sabsorted.backup.file

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

class BackupKeyTest {
    private val salt = ByteArray(16) { 9 }

    private fun check(
        typed: String,
        again: String = typed,
        hint: String? = null,
    ) = checkPassphrase(typed.toCharArray(), again.toCharArray(), hint)

    @Test
    fun `what a new passphrase and hint may be`() {
        assertEquals(PassphraseProblem.TOO_SHORT, check("seven.."))
        assertEquals(null, check("eight..."))
        assertEquals(PassphraseProblem.TOO_SHORT, check("\uD83D\uDE00".repeat(7)))
        assertEquals(PassphraseProblem.NOT_EQUAL, check(PASSPHRASE, "$PASSPHRASE "))
        assertEquals(PassphraseProblem.NOT_EQUAL, check(PASSPHRASE, PASSPHRASE.uppercase()))
        assertEquals(PassphraseProblem.HINT_TELLS, check(PASSPHRASE, hint = "it is MADE UP Passphrase!"))
        assertEquals(null, check(PASSPHRASE, hint = "made up"))
        assertEquals(null, check(PASSPHRASE, hint = ""))
        assertEquals(PassphraseProblem.HINT_TOO_LONG, check(PASSPHRASE, hint = "a".repeat(101)))
        assertEquals(null, check(PASSPHRASE, hint = "a".repeat(100)))
        assertEquals(PassphraseProblem.HINT_TOO_LONG, check(PASSPHRASE, hint = "\uD83D\uDE00".repeat(101)))
        assertEquals(null, check(PASSPHRASE, hint = "\uD83D\uDE00".repeat(100)))
    }

    @Test
    fun `the same Hindi passphrase from two keyboards is the same`() {
        val composed = Normalizer.normalize("क़ानून की किताब", Normalizer.Form.NFC)
        val typed = "\u0958ानून की किताब"
        assertFalse(composed == typed)

        assertEquals(null, check(composed, typed))
        val maker = Argon2KeyMaker()
        assertArrayEquals(
            maker.derive(composed.toCharArray(), salt, QUICK).bytes,
            maker.derive(typed.toCharArray(), salt, QUICK).bytes,
        )
    }

    @Test
    fun `a passphrase is cleared once it has been used`() {
        val chars = PASSPHRASE.toCharArray()
        Argon2KeyMaker().derive(chars, salt, QUICK)

        assertTrue(chars.all { it == '\u0000' })
    }

    /** Counts the derivations. */
    private class Counting : KeyMaker {
        private val real = Argon2KeyMaker()
        var derived = 0
        var noRoom = false
        override val canDerive = true

        override fun derive(
            passphrase: CharArray,
            salt: ByteArray,
            settings: Argon2Settings,
        ): BackupKey {
            if (noRoom) {
                passphrase.fill('\u0000')
                throw BackupFileException(FileProblem.TOO_LITTLE_MEMORY)
            }
            derived++
            return real.derive(passphrase, salt, settings)
        }
    }

    private fun fileWithSalt(salt: Byte): ByteArray {
        val key = Argon2KeyMaker().derive(PASSPHRASE.toCharArray(), ByteArray(16) { salt }, QUICK)
        return file(Protection.Passphrase(key, null))
    }

    private fun BackupReader.isComplete(
        bytes: ByteArray,
        unlock: Unlock,
    ) = runBlocking { read({ bytes.inputStream() }, unlock) {} } is ReadEnd.Complete

    @Test
    fun `one unlock opens files with other salts, deriving once for each`() {
        val keys = Counting()
        val reader = BackupReader(keys)
        val newest = fileWithSalt(1)
        val older = fileWithSalt(2)
        val typed = PASSPHRASE.toCharArray()
        Unlock.Passphrase(typed).use { unlock ->
            for (bytes in listOf(newest, older, newest, older)) assertTrue(reader.isComplete(bytes, unlock))
        }
        assertEquals(2, keys.derived)
        // The caller's array is its own to clear.
        assertEquals(PASSPHRASE, String(typed))
    }

    @Test
    fun `an unlock still works after a phone had too little memory`() {
        val keys = Counting().apply { noRoom = true }
        val reader = BackupReader(keys)
        val bytes = fileWithSalt(1)
        val unlock = Unlock.Passphrase(PASSPHRASE.toCharArray())

        assertThrows(BackupFileException::class.java) { reader.isComplete(bytes, unlock) }
        keys.noRoom = false
        assertTrue(reader.isComplete(bytes, unlock))
    }

    @Test
    fun `a cleared unlock is a mistake of the caller, never a wrong passphrase`() {
        val reader = BackupReader()
        val bytes = fileWithSalt(1)
        val unlock = Unlock.Passphrase(PASSPHRASE.toCharArray())
        val key = checkNotNull(reader.keyOf(reader.header(bytes.inputStream()), unlock))
        val copy = key.bytes.copyOf()

        unlock.clear()

        assertThrows(IllegalStateException::class.java) { reader.isComplete(bytes, unlock) }
        assertThrows(IllegalStateException::class.java) { reader.isComplete(fileWithSalt(2), unlock) }
        // A key handed out stays whole: it may still be on its way into a wrapped file.
        assertArrayEquals(copy, key.bytes)
        assertTrue(unlock.isEmpty())
    }

    @Test
    fun `the real settings`() {
        assertEquals(Argon2Settings(memoryKib = 65_536, iterations = 3, lanes = 4), Argon2Settings.DEFAULT)
        val maker = Argon2KeyMaker { 256L * 1024 * 1024 }
        assertTrue(maker.canDerive)
        val key = maker.derive(PASSPHRASE.toCharArray(), salt, Argon2Settings.DEFAULT)

        assertEquals(32, key.bytes.size)
        val bytes = file(Protection.Passphrase(key, null))
        assertTrue(read(bytes).end is ReadEnd.Complete)
    }

    @Test
    fun `derivation needs room`() {
        assertFalse(Argon2KeyMaker { 48L * 1024 * 1024 }.canDerive)
        assertTrue(Argon2KeyMaker { 80L * 1024 * 1024 }.canDerive)
        val refused =
            assertThrows(BackupFileException::class.java) {
                Argon2KeyMaker { 48L * 1024 * 1024 }.derive(PASSPHRASE.toCharArray(), salt, Argon2Settings.DEFAULT)
            }
        assertEquals(FileProblem.TOO_LITTLE_MEMORY, refused.problem)
        assertNotNull(Argon2KeyMaker { 48L * 1024 * 1024 }.derive(PASSPHRASE.toCharArray(), salt, QUICK))
    }

    @Test
    fun `a clear during the derivation leaves no key behind`() {
        val unlock = Unlock.Passphrase(PASSPHRASE.toCharArray())
        val made = ByteArray(32) { 1 }
        val keys =
            object : KeyMaker {
                override val canDerive = true

                override fun derive(
                    passphrase: CharArray,
                    salt: ByteArray,
                    settings: Argon2Settings,
                ): BackupKey {
                    unlock.clear()
                    return BackupKey(salt, settings, made)
                }
            }

        val end = runCatching { unlock.keyFor(ByteArray(32), Argon2Settings(1, 1, 1), keys) }

        assertTrue(end.exceptionOrNull() is IllegalStateException)
        assertTrue(unlock.isEmpty())
        assertTrue(made.all { it == 0.toByte() })
    }
}
