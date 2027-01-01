package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.file.Written
import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RestoreWorld
import com.itoolverse.sabsorted.backup.restore.manifest
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream

internal class Made(
    val bytes: ByteArray,
    val written: Written,
    val end: ContentEnd.Done?,
)

// A file written by the writer itself, from a made-up phone, and looked into as a restore does.
internal abstract class WrittenFileWorld {
    @get:Rule
    internal val world = RestoreWorld()

    @get:Rule
    val folder = TemporaryFolder()

    protected val store = FakeMessageStore()
    protected val content = FakeContent()

    protected fun longText(chars: Int) = "a".repeat(chars)

    protected fun write(extra: List<BackupRecord> = emptyList()): Made {
        val out = ByteArrayOutputStream()
        var end: ContentEnd? = null
        val written =
            BackupWriter(out, Protection.None, 1, "made-up").use { writer ->
                writer.write(manifest())
                val phone =
                    PhoneContent(store, content, FakeUnsent(), { OwnNumbers() }, folder.root.resolve("spool"))
                end =
                    runBlocking {
                        phone.messages { message ->
                            writer.write(message.record)
                            message.parts.forEach { part ->
                                part.open().use { writer.part(message.record.n, part.index, part.size, it) }
                            }
                        }
                    }
                extra.forEach(writer::write)
                writer.finish()
            }
        return Made(out.toByteArray(), written, end as ContentEnd.Done)
    }

    // As a run reads its file back, and then as a restore looks into it.
    protected fun preview(made: Made): Looked.Ready {
        val reader = BackupReader()
        var records = 0
        val end = runBlocking { reader.read({ made.bytes.inputStream() }, Unlock.None) { records++ } }
        assertEquals(made.written.messages, (end as ReadEnd.Complete).messages)
        assertEquals(made.written.records, records)
        world.files.real = { reader.source({ made.bytes.inputStream() }, Unlock.None) }
        return runBlocking { world.look() } as Looked.Ready
    }
}
