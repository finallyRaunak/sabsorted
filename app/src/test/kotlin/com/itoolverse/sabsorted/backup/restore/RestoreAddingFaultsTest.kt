package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.BackupWriter
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileParty
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.backup.file.Protection
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.xml.ExportContent
import com.itoolverse.sabsorted.backup.xml.ExportEnd
import com.itoolverse.sabsorted.backup.xml.PartBytes
import com.itoolverse.sabsorted.backup.xml.XmlExporter
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset

private val PHOTO = byteArrayOf(5, 6, 7, 8)

class RestoreAddingFaultsTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.drafts() = messages().count { it.box == MessageBox.DRAFT }

    @Test
    fun idReusedWhileAdding() =
        world.run {
            sync.store.add(storedSms(10_001, body = "Made-up old", dateMs = TIME + 1_000))
            file(
                sms(1, body = "Made-up old"),
                sms(2, body = "Made-up added"),
                BackupRecord.MessageNote(n = 1, binAt = TIME, archivedAt = TIME, markedSpamAt = TIME),
            )
            check(engine.begin(look(), false))
            var reads = 0
            files.onRead = { if (++reads == 2) sync.store.remove(sync.store.run { messagesRef() }) }
            engine.goOn()
            val added = messages().single()
            // The added message takes nothing of the deleted one.
            val note = noteOf(added.ref)
            assertEquals(listOf(null, null, null), listOf(note?.binAt, note?.archivedAt, note?.markedSpamAt))
        }

    @Test
    fun whenEveryMessageIsRefusedAtTheStartTheRunPauses() =
        world.run {
            file(*(1..25).map { sms(it, body = "Made-up bad $it") }.toTypedArray())
            adding.badWord = "bad"

            restore()

            assertEquals("PAUSED" to "STORE_UNREADABLE", state().toString() to problem())
        }

    private fun messagesRef() =
        com.itoolverse.sabsorted.data.model
            .MessageRef(MessageKind.SMS, 10_001)

    @Test
    fun halfDraftAfterRefusedAddress() =
        world.run {
            file(mms(1, listOf(picturePart(0, PHOTO))), chunk(1, 0, PHOTO))
            adding.halfDraft = true
            restore()
            adding.halfDraft = false
            engine.goOn()
            assertEquals(0, drafts())
        }

    @Test
    fun threePicturesTheStoreRefusesBlockTheRestForEver() =
        world.run {
            val bad =
                (1..3).flatMap {
                    listOf(
                        mms(it, listOf(picturePart(0, PHOTO)), subject = "bad"),
                        chunk(it, 0, PHOTO),
                    )
                }
            file(*(bad + sms(4)).toTypedArray())
            adding.badWord = "bad"
            restore()
            repeat(3) { engine.goOn() }
            assertEquals(listOf(1, "DONE"), listOf(messages().size, state().toString()))
        }

    @Test
    fun threeRefusedSmsScatteredInABatchPauseTheRun() =
        world.run {
            file(*(1..200).map { sms(it, body = if (it % 20 == 0) "bad $it" else "Made-up $it") }.toTypedArray())
            adding.badWord = "bad"
            restore()
            var goes = 1
            while (state().toString() == "PAUSED" && goes < 20) {
                engine.goOn()
                goes++
            }
            assertEquals("no three in a row, so one run", 1, goes)
        }

    @Test
    fun aSendRecordGoesToAMessageThatWasThere() =
        world.run {
            sync.store.add(storedSms(1, body = "Made-up own", dateMs = TIME + 1_000, box = MessageBox.FAILED))
            file(sms(1, body = "Made-up own", box = FileBox.FAILED, sendState = FileSendState.FAILED))
            sync.write(messages().single().ref)
            restore()
            val own = messages().single()
            val sends = sync.user.sends().sendsNaming(MessageKind.SMS, own.ref.id, sync.exactOf(own))
            assertEquals(emptyList<SendState>(), sends.map { it.state })
        }

    @Test
    fun roleLostWhileAPictureIsWritten() =
        world.run {
            file(mms(1, listOf(picturePart(0, PHOTO))), chunk(1, 0, PHOTO))
            adding.after = { if (it == "insertDraft") sync.phone.ready = false }
            restore()
            assertEquals("NO_ROLE", problem())
            adding.after = {}
            sync.phone.ready = true
            engine.goOn()
            assertEquals(listOf(0, 1), listOf(drafts(), messages().size))
        }

    @Test
    fun stopQueuedBehindAGoOnIsLost() =
        world.run {
            file(*(1..120).map { sms(it) }.toTypedArray())
            check(engine.begin(look(), false))
            coroutineScope {
                locks.restore.lock()
                launch(start = CoroutineStart.UNDISPATCHED) { engine.goOn() }
                launch(start = CoroutineStart.UNDISPATCHED) { engine.stop() }
                locks.restore.unlock()
            }
            assertEquals("FAILED", state().toString())
        }

    @Test
    fun twinsBothWaysAndArrival() =
        world.run {
            fun twin(id: Long) = storedSms(id, body = "Made-up twin", dateMs = TIME)
            sync.store.add(twin(1))
            file(*(1..3).map { sms(it, body = "Made-up twin", date = TIME) }.toTypedArray())
            check(engine.begin(look(), false))
            var reads = 0
            files.onRead = { if (++reads == 2) sync.store.add(twin(2)) }
            engine.goOn()
            val afterArrival = messages().size
            assertTrue("$afterArrival", afterArrival in 3..4)
            restore()
            val again = messages().size
            file(sms(1, body = "Made-up twin", date = TIME))
            restore()
            assertEquals(again, messages().size)
        }

    // Through the real writer and reader and the real XML export and import, in both orders.
    @Test
    fun ownBackupAndOwnXmlInBothOrders() =
        world.run {
            val own =
                listOf(
                    storedSms(1, body = "Made-up plain", dateMs = TIME + 123),
                    storedSms(2, body = "Made-up \u0001 control", dateMs = TIME + 2_000),
                    storedSms(3, body = "null", address = null, dateMs = TIME + 3_000),
                    storedSms(4, body = "", address = "", dateMs = TIME + 4_000),
                    storedSms(5, body = "Made-up \uD800 half", dateMs = TIME + 5_000, box = MessageBox.SENT),
                    storedSms(6, body = "Made-up failed\r\n\t\"<&>", dateMs = TIME + 6_000, box = MessageBox.FAILED),
                )
            val long = "Made-up long ".repeat(20_000)
            val pictures =
                listOf(
                    storedMms(
                        1,
                        dateMs = TIME + 7_000,
                        subject = "Made-up subject é",
                        parts =
                            listOf(
                                StoredPart(0, "application/smil", "<smil/>", 7, null),
                                StoredPart(1, "text/plain", "Made-up words", 13, null),
                                StoredPart(2, "image/jpeg", null, 4, shaOf(PHOTO)),
                            ),
                    ),
                    storedMms(
                        2,
                        dateMs = TIME + 8_000,
                        box = MessageBox.SENT,
                        parties =
                            listOf(
                                Party(PartyRole.TO, phoneSender(2)),
                                Party(PartyRole.TO, phoneSender(3)),
                            ),
                        parts = listOf(StoredPart(0, "text/plain", long, long.length.toLong(), null)),
                    ),
                )
            sync.store.clear()
            (own + pictures).forEach { sync.store.add(it) }
            val all = messages()
            val records = all.mapIndexed { at, message -> recordOf(at + 1, message) }
            val bytesOf: (Int, Int) -> ByteArray = { n, index ->
                all[n - 1]
                    .parts
                    .single { it.index == index }
                    .text
                    ?.toByteArray() ?: PHOTO
            }

            val backup = asBackup(records, bytesOf)
            val xml = asXml(records, bytesOf)
            val before = phoneContent().size
            files.real = { f ->
                if (f.source == RestoreSource.BACKUP) {
                    BackupReader().source({ backup.inputStream() }, Unlock.None)
                } else {
                    XmlSource({ xml.inputStream() }, scratchFolder)
                }
            }
            bothOrders(before)
        }

    private suspend fun RestoreWorld.bothOrders(before: Int) {
        val orders =
            listOf(
                listOf(RestoreSource.BACKUP, RestoreSource.XML),
                listOf(RestoreSource.XML, RestoreSource.BACKUP),
            )
        orders.forEach { order ->
            sync.store.clear()
            val sizes =
                order.map {
                    restore(it)
                    messages().size
                }
            // After our own XML, the two messages XML cannot hold as they are come a second time.
            val more = if (order.first() == RestoreSource.XML) 2 else 0
            assertEquals(order.toString(), before, sizes[0])
            assertEquals(order.toString(), before + more, sizes[1])
        }
    }

    private fun recordOf(
        n: Int,
        message: StoredMessage,
    ): BackupRecord.OfMessage {
        val box =
            when (message.box) {
                MessageBox.SENT -> FileBox.SENT
                MessageBox.FAILED -> FileBox.FAILED
                else -> FileBox.INBOX
            }
        return if (message.ref.kind == MessageKind.SMS) {
            val address = message.parties.firstOrNull()?.address
            BackupRecord.Sms(n, address, message.body, message.dateMs, null, box, message.isRead)
        } else {
            BackupRecord.Mms(
                n,
                message.parties.map { FileParty(it.role.name.lowercase(), it.address) },
                message.dateMs,
                null,
                box,
                message.isRead,
                message.subject,
                message.parts.map(::filePart),
            )
        }
    }

    // A long text goes as a part of its own, like a picture.
    private fun filePart(part: StoredPart): FilePart {
        val inline = part.text?.takeIf { it.length < 1000 }
        return FilePart(part.index, part.contentType, null, inline, part.byteLength.takeIf { inline == null })
    }

    private suspend fun asBackup(
        records: List<BackupRecord.OfMessage>,
        bytesOf: (Int, Int) -> ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        BackupWriter(out, Protection.None, TIME, "made-up").use { writer ->
            writer.write(manifest())
            records.forEach { record ->
                writer.write(record)
                (record as? BackupRecord.Mms)?.parts?.filter { it.size != null }?.forEach {
                    val bytes = bytesOf(record.n, it.index)
                    writer.part(record.n, it.index, bytes.size.toLong(), bytes.inputStream())
                }
            }
            writer.finish()
        }
        return out.toByteArray()
    }

    private suspend fun asXml(
        records: List<BackupRecord.OfMessage>,
        bytesOf: (Int, Int) -> ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val content =
            object : ExportContent {
                override suspend fun count() = records.size

                override suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean {
                    records.forEach { record -> each(record) { index -> bytesOf(record.n, index).inputStream() } }
                    return true
                }
            }
        check(XmlExporter(content, { TIME }, ZoneOffset.UTC).write(out) is ExportEnd.Done)
        return out.toByteArray()
    }
}
