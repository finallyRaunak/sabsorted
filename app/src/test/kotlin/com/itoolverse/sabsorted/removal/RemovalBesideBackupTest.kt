package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.backup.FakeContent
import com.itoolverse.sabsorted.backup.PhoneContent
import com.itoolverse.sabsorted.backup.StoredUnsentStates
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.run.BackupAlerts
import com.itoolverse.sabsorted.backup.run.FakeFolder
import com.itoolverse.sabsorted.backup.run.FakeKeyFile
import com.itoolverse.sabsorted.backup.run.FakeSettings
import com.itoolverse.sabsorted.backup.run.MemoryNotes
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.backup.run.RunnerParts
import com.itoolverse.sabsorted.backup.run.StepBackupRunner
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.store.PhoneClock
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.time.ZoneId
import java.time.ZoneOffset

private const val NEW_BODY = "Made-up line from a newcomer."

/** Where in a backup the delete comes. */
private enum class At(
    /** Whether the messages deleted there had been read, and so are in the file. */
    val isRead: Boolean,
) {
    BEFORE_ITS_ROW(false),
    BETWEEN_ROW_AND_PARTS(false),
    WHILE_A_PART_IS_COPIED(false),
    AFTER_THE_MESSAGE_BEFORE_ITS_CHOICES(true),
    DURING_THE_CHECK(true),
}

/** "Delete forever" and the emptying of the bin beside a backup that runs: neither waits for the other. */
class RemovalBesideBackupTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val temporary = TemporaryFolder()

    private lateinit var world: RemovalWorld
    private lateinit var content: FakeContent
    private lateinit var files: FakeFolder
    private lateinit var runner: StepBackupRunner
    private var isDone = false

    /** What happens during the short wait before a second look at a picture message. */
    private var meanwhile: () -> Unit = {}

    private fun phone() {
        // The store outlives a world, and so would what an earlier one hooked into it.
        sync.store.afterRead = {}
        world = RemovalWorld(sync, temporary.newFolder())
        content = FakeContent()
        files = FakeFolder()
        isDone = false
        meanwhile = {}
        val clock =
            object : PhoneClock {
                override fun nowMs() = sync.phone.now

                override fun zone(): ZoneId = ZoneOffset.UTC
            }
        val parts =
            RunnerParts(
                sync.databases,
                PhoneContent(
                    sync.store,
                    content,
                    StoredUnsentStates(sync.databases),
                    { OwnNumbers() },
                    temporary.newFolder(),
                ) { meanwhile() },
                files,
                FakeKeyFile(),
                sync.phone,
                FakeSettings(),
                MemoryNotes(),
                BackupAlerts({ FakeMessageAlerts() }, sync.phoneState),
                world.locks,
                clock,
                "1.0.0",
                { 0 },
            )
        runner = StepBackupRunner(parts, Dispatchers.Unconfined)
        world.onDelete = { if (it.kind == MessageKind.MMS) content.removeParts(it.id) }
    }

    private suspend fun picture(
        id: Long,
        words: String = "picture $id",
    ): StoredMessage {
        val part = content.filePart(id, 0, words.toByteArray())
        val message = storedMms(id = id, parts = listOf(part), dateMs = sync.phone.now)
        sync.arrive(message)
        return message
    }

    private suspend fun sms(id: Long) = world.arrive(id, "Made-up line $id.")

    // Runs [work] once, at [point] of the backup that reads [target].
    private fun at(
        point: At,
        target: MessageRef,
        work: suspend () -> Unit,
    ) {
        fun once() {
            if (isDone) return
            isDone = true
            runBlocking { withTimeout(10_000) { work() } }
        }
        when (point) {
            At.BEFORE_ITS_ROW -> sync.store.onCall = { if (it == "stubs") once() }
            At.BETWEEN_ROW_AND_PARTS -> content.onParts = { if (it == target.id) once() }
            At.WHILE_A_PART_IS_COPIED -> content.onOpen = { once() }
            At.AFTER_THE_MESSAGE_BEFORE_ITS_CHOICES -> afterItsRead(target, ::once)
            At.DURING_THE_CHECK -> files.step = { if (it == "before open") once() }
        }
    }

    // An SMS has been read with its batch. A picture message has been handed on once its part was copied and the
    // next page is asked for.
    private fun afterItsRead(
        target: MessageRef,
        work: () -> Unit,
    ) {
        if (target.kind == MessageKind.SMS) {
            sync.store.afterRead = { work() }
        } else {
            var isCopied = false
            content.onOpen = { if (it == content.rowId(target.id, 0)) isCopied = true }
            sync.store.onCall = { if (it == "stubs" && isCopied) work() }
        }
    }

    private suspend fun backUp() = runner.run(RunReason.ASKED)

    private suspend fun file(): List<BackupRecord> {
        val found = mutableListOf<BackupRecord>()
        val bytes =
            files.files.values
                .last()
                .bytes
        val end = BackupReader().read({ ByteArrayInputStream(bytes) }, Unlock.None) { found += it }
        assertTrue(end is ReadEnd.Complete)
        return found
    }

    // Done, read back, kept, and nothing counted as missing.
    private suspend fun assertGood(
        end: RunEnd,
        where: Any,
    ) {
        assertEquals("$where", RunEnd.Done, end)
        val dao = sync.databases.requireUser { it.backups() }
        val record = dao.all().last()
        assertTrue("$where", record.verifiedAt != null)
        assertTrue("$where", files.files.getValue(checkNotNull(record.uri)).isPublished)
        assertEquals("$where", OperationState.DONE, dao.operation()?.state)
        assertEquals("$where", 0, record.leftOutParts)
        assertEquals("$where", 0, record.unreadable)
        assertEquals("$where", 0, record.notDownloaded)
    }

    // The numbers of the messages the file marks as binned, and of all that it holds.
    private fun List<BackupRecord>.binned() =
        filterIsInstance<BackupRecord.MessageNote>().filter { it.binAt != null }.mapNotNull { it.n }.toSet()

    private fun List<BackupRecord>.numbers() = filterIsInstance<BackupRecord.OfMessage>().map { it.n }.toSet()

    // Two SMS and two picture messages, all in the bin. [many] deletes all of them at once, else the second of
    // [kind].
    private fun delete(
        point: At,
        kind: MessageKind,
        many: Boolean,
        bySweep: Boolean = false,
    ) = runBlocking<Unit> {
        phone()
        world.confirmed()
        val all = listOf(sms(1), sms(2), picture(1), picture(2))
        world.binned(*all.toTypedArray())
        // Stays out of the bin: a phone with no message makes no backup.
        sms(9)
        if (bySweep) world.pass(31 * DAY)
        val first = all.first { it.ref.kind == kind }
        val target = if (many) all else listOf(first)
        var removed = -1
        at(point, first.ref) {
            if (bySweep) {
                world.removal.emptyDue()
                removed = world.deleted.size
            } else {
                removed = world.delete(*target.toTypedArray()).removed
            }
        }

        val end = backUp()

        val where = "$point $kind many=$many sweep=$bySweep"
        val deleted = if (bySweep) all else target
        assertGood(end, where)
        assertEquals(where, deleted.size, removed)
        val file = file()
        val kept = all.size - deleted.size + 1
        val unbinned = file.filterIsInstance<BackupRecord.Sms>().single { it.body == "Made-up line 9." }.n
        // Each message in the file is in the bin there, as it was when it was read.
        assertEquals(where, file.numbers() - unbinned, file.binned())
        // Nothing is said of a message that the file does not hold.
        assertTrue(where, file.filterIsInstance<BackupRecord.MessageNote>().all { it.n != null })
        if (!point.isRead) assertTrue(where, file.numbers().size >= kept)
        if (point == At.DURING_THE_CHECK) assertEquals(where, all.size + 1, file.numbers().size)
        if (!point.isRead && point != At.BETWEEN_ROW_AND_PARTS && point != At.WHILE_A_PART_IS_COPIED) {
            assertEquals(where, kept, file.numbers().size)
        }
        file.filterIsInstance<BackupRecord.Mms>().forEach { mms ->
            assertTrue(where, mms.parts.none { it.leftOut })
        }
    }

    private fun points(kind: MessageKind) =
        At.entries.filter {
            kind == MessageKind.MMS || (it != At.BETWEEN_ROW_AND_PARTS && it != At.WHILE_A_PART_IS_COPIED)
        }

    private fun each(work: (At, MessageKind) -> Unit) =
        MessageKind.entries.forEach { kind ->
            points(kind).forEach { point ->
                sync.reset()
                work(point, kind)
            }
        }

    @Test
    fun `one message deleted at any point leaves the backup done`() = each { point, kind -> delete(point, kind, false) }

    @Test
    fun `many deleted at any point leave the backup done`() = each { point, kind -> delete(point, kind, true) }

    @Test
    fun `the bin emptied at any point leaves the backup done`() =
        each { point, kind -> delete(point, kind, true, bySweep = true) }

    @Test
    fun `a picture message that goes while its part is copied is left out whole`() =
        runBlocking<Unit> {
            phone()
            sms(1)
            val message = picture(1)
            world.binned(message)
            at(At.WHILE_A_PART_IS_COPIED, message.ref) { world.delete(message) }

            assertGood(backUp(), "copy")

            assertTrue(file().none { it is BackupRecord.Mms })
            assertTrue(file().none { it is BackupRecord.MessageNote })
        }

    // Android takes the parts of a picture message away before the message.
    @Test
    fun `a picture message whose parts go first while they are copied is left out whole`() =
        runBlocking<Unit> {
            phone()
            sms(1)
            picture(1)
            content.onOpen = { content.removeParts(1) }
            meanwhile = { sync.store.remove(MessageRef(MessageKind.MMS, 1)) }

            assertGood(backUp(), "parts first")

            assertTrue(file().none { it is BackupRecord.Mms })
        }

    @Test
    fun `a picture message that goes after one failed look at its parts is just gone`() =
        runBlocking<Unit> {
            phone()
            sms(1)
            val message = picture(1)
            world.binned(message)
            var looks = 0
            content.onParts = {
                if (++looks == 1) {
                    content.partsFail += it
                } else if (looks == 2) {
                    content.partsFail -= it
                    runBlocking { world.delete(message) }
                }
            }

            assertGood(backUp(), "second look")

            assertTrue(file().none { it is BackupRecord.Mms })
        }

    @Test
    fun `an id used again holds the new message whole or not at all, and none of the old choices`() {
        MessageKind.entries.forEach { kind ->
            points(kind).forEach { point ->
                sync.reset()
                reused(point, kind)
            }
        }
    }

    // The old one is the newest of its kind, so the newcomer is given its id.
    private fun reused(
        point: At,
        kind: MessageKind,
    ) = runBlocking<Unit> {
        phone()
        sms(1)
        picture(1)
        world.pass(1_000)
        val old = if (kind == MessageKind.SMS) sms(2) else picture(2)
        world.binned(old)
        at(point, old.ref) {
            world.delete(old)
            world.pass(1_000)
            if (kind == MessageKind.SMS) world.arrive(2, NEW_BODY) else picture(2, NEW_BODY)
        }

        val end = backUp()

        val where = "$point $kind"
        assertGood(end, where)
        val file = file()
        val binned = file.binned()
        val ofOld = file.filterIsInstance<BackupRecord.OfMessage>().filter { it.dateOf() == old.dateMs }
        val newer = file.filterIsInstance<BackupRecord.OfMessage>().filter { it.dateOf() > old.dateMs }
        // Only the old one is in the bin, and it is there whenever the file holds it.
        assertEquals(where, ofOld.map { it.n }.toSet(), binned)
        assertEquals(where, if (point.isRead) 1 else 0, ofOld.size)
        assertTrue(where, newer.size <= 1)
        (ofOld + newer).forEach { message ->
            val isNew = message in newer
            when (message) {
                is BackupRecord.Sms -> {
                    assertEquals(where, if (isNew) NEW_BODY else "Made-up line 2.", message.body)
                }

                is BackupRecord.Mms -> {
                    val words = if (isNew) NEW_BODY else "picture 2"
                    assertEquals(where, words.length.toLong(), message.parts.single().size)
                    assertTrue(where, !message.parts.single().leftOut)
                }
            }
        }
    }

    private fun BackupRecord.OfMessage.dateOf() =
        when (this) {
            is BackupRecord.Sms -> date
            is BackupRecord.Mms -> date
        }

    // With texts only, nothing but the message's own date tells that the parts listed are another's.
    @Test
    fun `an id used again between a picture message and its parts gives the newcomer, not the old one`() =
        runBlocking<Unit> {
            phone()
            sms(1)

            suspend fun text(words: String): StoredMessage {
                content.plainPart(1, 0)
                val message = storedMms(parts = listOf(textPart(0, words)), dateMs = sync.phone.now)
                sync.arrive(message)
                return message
            }
            val old = text("Made-up old words.")
            world.binned(old)
            at(At.BETWEEN_ROW_AND_PARTS, old.ref) {
                world.delete(old)
                world.pass(1_000)
                text(NEW_BODY)
            }

            assertGood(backUp(), "texts")

            val held = file().filterIsInstance<BackupRecord.Mms>().single()
            assertEquals(NEW_BODY, held.parts.single().text)
        }

    @Test
    fun `after many deletes during a backup the older ones are kept and asked about`() =
        runBlocking<Unit> {
            phone()
            val messages = (1L..10L).map { sms(it) }
            assertEquals(RunEnd.Done, backUp())
            world.binned(*messages.take(8).toTypedArray())
            at(At.BEFORE_ITS_ROW, messages.first().ref) { world.delete(*messages.take(8).toTypedArray()) }

            assertEquals(RunEnd.Done, backUp())

            val records = sync.databases.requireUser { it.backups().all() }
            assertEquals(listOf(10, 2), records.map { it.messageCount })
            assertTrue(records.last().needsAnswer)
            assertEquals(2, files.files.size)
        }

    @Test
    fun `choices of a deleted message are those it had, and one taken back is not brought again`() =
        runBlocking<Unit> {
            phone()
            val message = sms(1)
            val other = sms(2)
            sync.decisions.setStarred(sync.handle(message), true)
            sync.decisions.setStarred(sync.handle(other), true)
            world.binned(message)
            at(At.AFTER_THE_MESSAGE_BEFORE_ITS_CHOICES, message.ref) {
                sync.decisions.setStarred(sync.handle(other), false)
                world.delete(message)
            }

            assertGood(backUp(), "choices")

            val notes = file().filterIsInstance<BackupRecord.MessageNote>()
            val kept = notes.single { it.starredAt != null }
            assertTrue(kept.binAt != null && kept.n != null)
        }
}
