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
import kotlin.concurrent.thread

class KeyFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Keeps its keys by alias, as the Keystore does: what was wrapped opens only while its key is there. */
    private class FakeWrapper : KeyWrapper {
        var lost = false
        var broken = false
        var keepsAll = false
        private var made = 0
        val kept = mutableSetOf<String>()

        override fun wrap(bytes: ByteArray): Wrapped? {
            if (broken) return null
            val alias = "fake.${++made}"
            kept += alias
            return Wrapped(alias, byteArrayOf(made.toByte()) + bytes.reversedArray())
        }

        override fun unwrap(wrapped: Wrapped): ByteArray? {
            val bytes = wrapped.bytes
            val opens = !lost && wrapped.alias in kept && wrapped.alias == "fake.${bytes.firstOrNull()}"
            return if (opens) bytes.copyOfRange(1, bytes.size).reversedArray() else null
        }

        override fun aliases(): Set<String> = kept.toSet()

        override fun delete(alias: String) {
            check(!keepsAll) { "the app ends here" }
            kept -= alias
        }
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

    /** The app ends at one step of a write: before the rename, after it, or before the old key is removed. */
    private fun writeThatEnds(
        at: String,
        protection: Protection,
    ) {
        val stops =
            object : SafeFiles() {
                override fun rename(
                    from: File,
                    to: File,
                ) = if (at == "before the rename") throw IOException(at) else super.rename(from, to)

                override fun sync(path: File) =
                    if (at ==
                        "after the rename"
                    ) {
                        throw IOException(at)
                    } else {
                        super.sync(path)
                    }
            }
        wrapper.keepsAll = at == "before the old key is removed"
        FileKeyFile(file, wrapper, stops).write(protection)
        wrapper.keepsAll = false
    }

    @Test
    fun `an end after any step leaves the old or the new key usable`() {
        val new = quickKey("another passphrase")
        val steps =
            mapOf(
                "before the rename" to key,
                "after the rename" to new,
                "before the old key is removed" to new,
            )
        for ((step, expected) in steps) {
            assertTrue(keys.write(Protection.Passphrase(key, null)))

            writeThatEnds(step, Protection.Passphrase(new, null))

            assertEquals(step, KeyState.PROTECTED, keys.state())
            assertArrayEquals(step, expected.bytes, (keys.read() as Protection.Passphrase).key.bytes)
            // The read removed what was left over.
            assertEquals(step, 1, wrapper.kept.size)
        }
    }

    @Test
    fun `a new key never takes the place of the old one before the file is written`() {
        keys.write(Protection.Passphrase(key, null))
        val old = wrapper.kept.single()

        writeThatEnds("before the rename", Protection.Passphrase(key, null))

        assertTrue(old in wrapper.kept)
        assertEquals(2, wrapper.kept.size)
    }

    @Test
    fun `no key is removed while the file cannot be read`() {
        keys.write(Protection.Passphrase(key, null))
        writeThatEnds("before the rename", Protection.Passphrase(key, null))
        wrapper.lost = true

        assertEquals(KeyState.LOST, keys.state())
        assertEquals(2, wrapper.kept.size)
    }

    @Test
    fun `no passphrase needs no key`() {
        keys.write(Protection.Passphrase(key, null))

        assertTrue(keys.write(Protection.None))

        assertTrue(wrapper.kept.isEmpty())
    }

    @Test
    fun `a read during a write does not remove the key being written`() {
        keys.write(Protection.Passphrase(key, null))
        var other: Thread? = null
        var waited = false
        val slow =
            object : SafeFiles() {
                override fun rename(
                    from: File,
                    to: File,
                ) {
                    other = thread { shared.read() }.also { it.join(200) }
                    waited = other?.isAlive == true
                    super.rename(from, to)
                }
            }
        shared = FileKeyFile(file, wrapper, slow)

        assertTrue(shared.write(Protection.Passphrase(key, null)))
        other?.join()

        assertTrue(waited)
        assertEquals(KeyState.PROTECTED, shared.state())
    }

    private lateinit var shared: KeyFile
}
