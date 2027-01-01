package com.itoolverse.sabsorted.backup.file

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

    @Test
    fun `an unlock derives once and can be used again`() {
        val bytes = file(protections()[1])
        val chars = PASSPHRASE.toCharArray()
        val unlock = Unlock.Passphrase(chars)

        assertTrue(read(bytes, unlock).end is ReadEnd.Complete)
        assertTrue(chars.all { it == '\u0000' })
        assertTrue(read(bytes, unlock).end is ReadEnd.Complete)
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
}
