package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.ContentPart
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

private const val SEEDS = 400

/** One reading of a made-up phone that changes and misbehaves under it. Each message has a text of its own. */
private class Shaken(
    seed: Int,
    spool: java.io.File,
) {
    private val random = Random(seed)
    private val real = FakeMessageStore()
    private val parts = FakeContent()

    /** The texts of the messages that were there at the start and were never deleted. */
    private val kept = mutableSetOf<String>()

    /** Parts taken away, whose message goes at the next wait. */
    private val going = mutableSetOf<MessageRef>()

    // One answer of the reading is blank, once.
    private val blankAt = random.nextInt(60)
    private var calls = 0

    private fun isBlank() = calls++ == blankAt

    private val store =
        object : MessageStore by real {
            override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> {
                shake()
                return if (isBlank()) StoreAnswer.Rows(emptyList()) else real.read(refs)
            }

            override suspend fun stubsAt(refs: Collection<MessageRef>): StoreAnswer<List<MessageStub>> {
                shake()
                return if (isBlank()) StoreAnswer.Rows(emptyList()) else real.stubsAt(refs)
            }

            override suspend fun stubs(
                kind: MessageKind,
                afterId: Long,
                limit: Int,
            ): StoreAnswer<List<MessageStub>> {
                shake()
                return if (isBlank()) StoreAnswer.Rows(emptyList()) else real.stubs(kind, afterId, limit)
            }
        }

    private val content =
        object : ContentStore by parts {
            override suspend fun parts(messageId: Long): StoreAnswer<List<ContentPart>> {
                shake()
                return if (isBlank()) StoreAnswer.Rows(emptyList()) else parts.parts(messageId)
            }
        }

    private val phone =
        PhoneContent(store, content, FakeUnsent(), { OwnNumbers() }, spool) {
            going.toList().forEach(::delete)
        }

    private val pictures = mutableMapOf<Long, StoredMessage>()

    init {
        parts.onOpen = { shake() }
        (1L..random.nextLong(1, 5)).forEach { id ->
            real.add(storedSms(id = id, body = "sms $id"))
            kept += "sms $id"
        }
        (1L..random.nextLong(1, 5)).forEach(::picture)
    }

    private fun picture(id: Long) {
        val held = mutableListOf<StoredPart>()
        repeat(random.nextInt(0, 3)) { place ->
            held += parts.filePart(id, place, byteArrayOf(id.toByte(), place.toByte(), 7))
            if (random.nextInt(4) == 0) parts.breaks[parts.rowId(id, place)] = 1
        }
        if (random.nextBoolean()) {
            parts.plainPart(id, held.size)
            held += textPart(held.size, "made-up words")
        }
        val message = storedMms(id = id, parts = held, subject = "mms $id")
        pictures[id] = message
        real.add(message)
        kept += "mms $id"
    }

    private fun textOf(ref: MessageRef) = if (ref.kind == MessageKind.SMS) "sms ${ref.id}" else "mms ${ref.id}"

    private fun delete(ref: MessageRef) {
        going -= ref
        kept -= textOf(ref)
        if (ref.kind == MessageKind.MMS) parts.removeParts(ref.id)
        real.remove(ref)
    }

    private fun shake() {
        if (random.nextInt(8) != 0) return
        val kind = if (random.nextBoolean()) MessageKind.SMS else MessageKind.MMS
        val ref = MessageRef(kind, random.nextLong(1, 5))
        val text = textOf(ref)
        if (text !in kept) return
        val message = pictures[ref.id]?.takeIf { kind == MessageKind.MMS }
        when (random.nextInt(5)) {
            0 -> {
                delete(ref)
            }

            // As Android, the parts first. The message follows at once or at the next wait.
            1 -> {
                if (message != null) {
                    kept -= text
                    going += ref
                    parts.removeParts(ref.id)
                }
            }

            2 -> {
                if (message != null && message.parts.isNotEmpty()) {
                    parts.renumber(ref.id, random.nextInt(message.parts.size))
                }
            }

            3 -> {
                if (message != null) {
                    val later =
                        storedMms(id = ref.id, parts = message.parts, subject = text, dateMs = message.dateMs + 1_000)
                    pictures[ref.id] = later
                    real.replace(ref, later)
                }
            }
        }
    }

    /** What is wrong with the reading, or null. */
    suspend fun wrong(): String? {
        val handed = mutableListOf<String>()
        val end =
            phone.messages { message ->
                handed +=
                    when (val record = message.record) {
                        is BackupRecord.Sms -> record.body
                        is BackupRecord.Mms -> record.subject.orEmpty()
                    }
            }
        if (end !is ContentEnd.Done) return null
        val missing = kept - handed.toSet()
        return when {
            missing.size > end.unreadable -> "missing $missing, ${end.unreadable} counted"
            handed.size != handed.toSet().size -> "twice $handed"
            else -> null
        }
    }
}

/** A message that was not deleted is in the file, or is counted, or the reading fails. */
class ContentReadRandomTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `no message that stays on the phone is left out in silence`() =
        runBlocking {
            val wrong =
                (1..SEEDS).mapNotNull { seed ->
                    Shaken(seed, folder.root.resolve("spool")).wrong()?.let { "seed $seed: $it" }
                }

            assertEquals(wrong.take(5).joinToString("\n"), 0, wrong.size)
        }
}
