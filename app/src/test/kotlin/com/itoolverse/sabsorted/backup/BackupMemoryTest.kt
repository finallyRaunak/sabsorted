package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.restore.manifest
import com.itoolverse.sabsorted.backup.run.NoteNumbers
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.OutputStream

private const val MANY = 100_000L
private const val MIB = 1024 * 1024L

/** What a backup of so many may keep hold of. Measured at well under half of this. */
private const val MOST_HELD = 96 * MIB

/** Makes each message when it is asked for, so that the store holds none of what is measured. */
private class ManyMessages : MessageStore by FakeMessageStore() {
    private fun message(id: Long) = storedSms(id = id, body = "Made-up message number $id ".repeat(4))

    override suspend fun highestIds() = StoreAnswer.Rows(HighestIds(MANY, 0))

    override suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> {
        val first = maxOf(afterId, 0) + 1
        val last = if (kind == MessageKind.SMS) minOf(MANY, first + limit - 1) else 0
        return StoreAnswer.Rows(
            (first..last).map { id ->
                message(id).let { MessageStub(it.ref, it.dateMs, it.box, it.isRead, it.threadId, null, null) }
            },
        )
    }

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> =
        StoreAnswer.Rows(refs.map { message(it.id) })
}

private fun heldBytes(): Long {
    val runtime = Runtime.getRuntime()
    repeat(2) { System.gc() }
    return runtime.totalMemory() - runtime.freeMemory()
}

class BackupMemoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    // The messages are streamed. What grows with them is their ids, and what a note would need to name each.
    @Test
    fun `a backup of 100,000 SMS holds a bounded amount at once`() {
        val phone =
            PhoneContent(ManyMessages(), FakeContent(), FakeUnsent(), { OwnNumbers() }, folder.root.resolve("spool"))
        val numbers = NoteNumbers(emptyList())
        val before = heldBytes()
        var atEnd = 0L

        val written =
            BackupWriter(OutputStream.nullOutputStream(), Protection.None, 1, "made-up").use { writer ->
                writer.write(manifest())
                runBlocking {
                    phone.messages {
                        writer.write(it.record)
                        numbers.add(it)
                        if (it.record.n.toLong() == MANY) atEnd = heldBytes()
                    }
                }
                writer.finish()
            }

        assertEquals(MANY.toInt(), written.messages)
        val held = atEnd - before
        println("A backup of $MANY SMS held ${held / MIB} MiB at its last message")
        assertTrue("held ${held / MIB} MiB", held in 1..MOST_HELD)
    }
}
