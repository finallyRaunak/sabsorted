package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.Argon2Settings
import com.itoolverse.sabsorted.backup.file.BackupKey
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.KeyWrapper
import com.itoolverse.sabsorted.backup.file.Wrapped
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class FakeWrapper : KeyWrapper {
    private val kept = HashMap<String, ByteArray>()
    private var made = 0

    override fun wrap(bytes: ByteArray): Wrapped {
        val alias = "restore_wrap.${++made}"
        kept[alias] = bytes.copyOf()
        return Wrapped(alias, byteArrayOf(made.toByte()))
    }

    override fun unwrap(wrapped: Wrapped): ByteArray? = kept[wrapped.alias]?.copyOf()

    override fun aliases(): Set<String> = kept.keys.toSet()

    override fun delete(alias: String) {
        kept.remove(alias)
    }
}

class StoredRestoreFilesTest {
    private val wrapper = FakeWrapper()
    private val files = StoredRestoreFiles(BackupReader(), wrapper, { error("no file") }, { error("no file") })
    private val key = BackupKey(byteArrayOf(1, 2), Argon2Settings.DEFAULT, byteArrayOf(3, 4, 5))

    @Test
    fun aKeptKeyComesBackAsItWas() {
        val back = checkNotNull(files.unwrap(checkNotNull(files.wrap(key))))

        assertArrayEquals(key.salt, back.salt)
        assertArrayEquals(key.bytes, back.bytes)
        assertEquals(key.settings, back.settings)
    }

    @Test
    fun onlyTheKeyInUseStays() {
        val first = checkNotNull(files.wrap(key))
        val second = checkNotNull(files.wrap(key))

        files.dropKeys(second)

        assertNull(files.unwrap(first))
        assertEquals(setOf("restore_wrap.2"), wrapper.aliases())
        files.dropKeys(null)
        assertEquals(emptySet<String>(), wrapper.aliases())
    }
}
