package com.itoolverse.sabsorted.backup.file

import com.itoolverse.sabsorted.data.db.SafeFiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class KeyFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Reverses the bytes behind a mark: enough to see that nothing is stored as it was. */
    private class FakeWrapper : KeyWrapper {
        var lost = false
        var broken = false

        override fun wrap(bytes: ByteArray): ByteArray? = if (broken) null else byteArrayOf(7) + bytes.reversedArray()

        override fun unwrap(bytes: ByteArray): ByteArray? =
            if (lost || bytes.firstOrNull() != 7.toByte()) null else bytes.copyOfRange(1, bytes.size).reversedArray()
    }

    private val wrapper = FakeWrapper()
    private val file by lazy { File(folder.root, "no_backup/backup_key") }
    private val keys by lazy { FileKeyFile(file, wrapper) }
    private val key = quickKey()

    @Test
    fun `no file means backup was never on`() {
        assertEquals(KeyState.NEVER_ON, keys.state())
        assertEquals(null, keys.read())
    }

    @Test
    fun `no passphrase`() {
        assertTrue(keys.write(Protection.None))

        assertEquals(KeyState.OPEN, keys.state())
        assertEquals(Protection.None, keys.read())
    }

    @Test
    fun `a passphrase keeps its key, salt, settings and hint, the key never as it is`() {
        assertTrue(keys.write(Protection.Passphrase(key, "made up hint")))

        assertEquals(KeyState.PROTECTED, keys.state())
        val read = keys.read() as Protection.Passphrase
        assertArrayEquals(key.bytes, read.key.bytes)
        assertArrayEquals(key.salt, read.key.salt)
        assertEquals(QUICK, read.key.settings)
        assertEquals("made up hint", read.hint)
        assertFalse(
            file.readText().contains(
                java.util.Base64
                    .getEncoder()
                    .encodeToString(key.bytes)
                    .take(20),
            ),
        )

        assertTrue(keys.write(Protection.Passphrase(key, null)))
        assertEquals(null, (keys.read() as Protection.Passphrase).hint)
    }

    @Test
    fun `a key that cannot be unwrapped is lost, never open`() {
        keys.write(Protection.Passphrase(key, null))
        wrapper.lost = true

        assertEquals(KeyState.LOST, keys.state())
        assertEquals(null, keys.read())
    }

    @Test
    fun `a file that cannot be understood is lost, never open`() {
        keys.write(Protection.Passphrase(key, "made up hint"))
        val stored = file.readText()
        keys.write(Protection.None)
        val none = file.readText()

        val damaged =
            (0 until stored.length).map { stored.take(it) } +
                (0 until none.length).map { none.take(it) } +
                listOf("garbage", "$none ", stored.dropLast(4), stored.substring(0, stored.length - 8) + "!!!!!!!!")
        for (text in damaged) {
            file.writeText(text)
            assertEquals("length ${text.length}", KeyState.LOST, keys.state())
        }
        file.delete()
        file.mkdirs()
        assertEquals(KeyState.LOST, keys.state())
        assertEquals(null, keys.read())
    }

    @Test
    fun `a wrapper that fails or throws leaves what was there`() {
        keys.write(Protection.Passphrase(key, null))
        wrapper.broken = true

        assertFalse(keys.write(Protection.Passphrase(quickKey("another passphrase"), null)))
        assertArrayEquals(key.bytes, (keys.read() as Protection.Passphrase).key.bytes)
    }

    @Test
    fun `the file is replaced in one write`() {
        keys.write(Protection.None)
        val stops =
            object : SafeFiles() {
                override fun rename(
                    from: File,
                    to: File,
                ) = throw IOException("the app ends here")
            }

        assertFalse(FileKeyFile(file, wrapper, stops).write(Protection.Passphrase(key, null)))
        assertEquals(KeyState.OPEN, keys.state())
    }
}
