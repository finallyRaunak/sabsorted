package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.store.AndroidPictureSendStore
import com.itoolverse.sabsorted.data.store.OutgoingPicture
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.messaging.fake.FakeFetchedTables
import com.itoolverse.sabsorted.messaging.fake.FakeReceiveTables
import com.itoolverse.sabsorted.messaging.mms.pdu.readSendRequest
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.UndoTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal const val ME = "+910000000009"
internal const val ASHA = "+910000000001"
internal const val RAVI = "+910000000002"
internal const val GROUP = "made-up group"

/** A "photo" of the fake codec: the mark of a JPEG, then its long side in two bytes. */
internal fun photo(
    longSide: Int,
    size: Int = 5_000,
) = ByteArray(size).also {
    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte()).copyInto(it)
    it[4] = (longSide shr 8).toByte()
    it[5] = longSide.toByte()
}

/** A picture of [side] and quality takes side * side * quality / 1000 bytes: 356 KB at 2048 and 85. */
internal class FakeCodec : PictureCodec {
    val opened = mutableListOf<Int>()
    var encodes = 0
    var open = 0

    @Suppress("ReturnCount") // Each file it cannot decode.
    override fun open(
        file: File,
        maxSide: Int,
        orientation: Int,
    ): Picture? {
        val head = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.size > 5 } ?: return null
        val own = (head[4].toInt() and 0xFF) * 256 + (head[5].toInt() and 0xFF)
        if (own == 0) return null
        opened += maxSide
        open++
        val side = minOf(own, maxSide)
        return object : Picture {
            override val longSide = side

            override fun writeJpeg(
                out: OutputStream,
                quality: Int,
            ): Boolean {
                encodes++
                out.write(ByteArray((side.toLong() * side * quality / 1000).toInt().coerceAtLeast(4)))
                return true
            }

            override fun close() {
                this@FakeCodec.open--
            }
        }
    }
}

/** The files, which can be told to fail. */
internal class FaultyFiles(
    folder: File,
    private val point: () -> Unit,
) : SendFiles(folder) {
    var failsWrites = false
    var failsReads = false
    var failsDeletes = false

    override fun size(name: String): Long = if (failsReads) 0 else super.size(name)

    override fun read(name: String): ByteArray? {
        point()
        return if (failsReads) null else super.read(name)
    }

    override fun copy(
        name: String,
        from: InputStream,
        limit: Long,
    ): Copied {
        point()
        return if (failsWrites) Copied.FAILED else super.copy(name, from, limit).also { point() }
    }

    override fun delete(name: String): Boolean {
        point()
        return !failsDeletes && super.delete(name)
    }
}

internal class Given(
    val to: List<String>,
    val texts: List<String>,
    val size: Int,
    val subId: Int,
    val address: ResultAddress,
)

internal class TextPick(
    private val bytes: ByteArray?,
    override val type: String?,
    override val name: String?,
) : Picked {
    override fun open(): InputStream? = bytes?.let(::ByteArrayInputStream)
}

/** One phone that sends picture messages, over the world that sends SMS. */
internal class PictureWorld : Closeable {
    private val folder = TemporaryFolder().apply { create() }
    val world = SendWorld()
    val android = FakeReceiveTables()
    val tables = FakeFetchedTables(android)
    private val access =
        object : SmsAccess {
            override fun isReady() = world.store.hasAccess
        }
    val codec = FakeCodec()
    var limits = PictureLimits()
    var choices: PictureChoices? = PictureChoices()
    var own: Map<Int, String>? = mapOf(1 to ME)
    val given = mutableListOf<Given>()
    var throwsOnSend = false

    /** The store takes no call of sending. */
    var refusesRows = false
    private var clock = 1_800_000_000_000L

    private val whole = AndroidPictureSendStore(access, tables)
    val store: PictureSendStore =
        object : PictureSendStore by whole {
            override fun rows(transactionId: String) = also { world.point() }.let { whole.rows(transactionId) }

            override fun insertDraft(message: OutgoingPicture): Long {
                world.point()
                return if (refusesRows) 0 else whole.insertDraft(message).also { world.point() }
            }

            override fun fill(
                id: Long,
                message: OutgoingPicture,
            ): Boolean {
                world.point()
                return whole.fill(id, message).also { world.point() }
            }

            override fun setBox(
                id: Long,
                transactionId: String,
                box: com.itoolverse.sabsorted.data.model.MessageBox,
                subId: Int?,
            ): Boolean {
                world.point()
                return !refusesRows && whole.setBox(id, transactionId, box, subId).also { world.point() }
            }

            override fun delete(
                id: Long,
                transactionId: String,
            ): Boolean {
                world.point()
                return !refusesRows && whole.delete(id, transactionId).also { world.point() }
            }
        }

    lateinit var files: FaultyFiles
        private set
    lateinit var sender: PictureSender
        private set
    lateinit var attachments: PictureAttachments
        private set

    init {
        start()
    }

    private fun start() {
        files = FaultyFiles(folder.root.resolve("send"), world::point)
        world.pictureBoxes = PictureRows(store, world.databasesThere, files)
        val composer = PictureCompose(files, Shrinker(codec))
        sender =
            PictureSender(
                PictureSendParts(
                    databases = world.databasesThere,
                    sender = world.sender,
                    store = store,
                    files = files,
                    composer = composer,
                    port = world.radio,
                    sendPort = { file, subId, address ->
                        world.point()
                        check(!throwsOnSend) { "made up failure" }
                        val bytes = checkNotNull(files.file(file).readBytes())
                        val read = checkNotNull(readSendRequest(bytes))
                        val texts = read.parts.filter { it.contentType == "text/plain" }.map { it.text }
                        given += Given(read.to, texts, bytes.size, subId, address)
                        world.point()
                    },
                    limits = { limits },
                    access = access,
                    results = world.recorder,
                    choices = { checkNotNull(choices) },
                    ownNumbers = { own },
                    timer = UndoTimer { delayMs, work -> world.timers += delayMs to work },
                    clock = {
                        clock += 1_000L
                        clock
                    },
                    io = Dispatchers.Unconfined,
                ),
            )
        attachments =
            PictureAttachments(
                world.databasesThere,
                world.sender,
                files,
                composer,
                { limits },
                { checkNotNull(choices) },
                { clock },
                Dispatchers.Unconfined,
            )
    }

    /** The process ends and another starts over the same files and phone, and does what a start does. */
    fun restart(recovers: Boolean = true) {
        world.restart()
        start()
        if (recovers) recover()
    }

    fun recover() =
        runBlocking {
            world.sender.recover()
            sender.recover()
        }

    fun draft(
        text: String,
        chat: String = GROUP,
    ) = runBlocking {
        world.sender.saveDraft(world.sender.boxRead(), DraftRow(chat, "$ASHA\n$RAVI", text, updatedAt = 0))
    }

    fun attach(
        bytes: ByteArray? = photo(4000),
        type: String? = "image/jpeg",
        name: String? = "holiday.jpg",
        chat: String = GROUP,
    ) = runBlocking { attachments.attach(chat, listOf(ASHA, RAVI), TextPick(bytes, type, name), 1) }

    fun send(
        vararg to: String = arrayOf(ASHA, RAVI),
        chat: String = GROUP,
        subId: Int = 1,
    ) = runBlocking { sender.fromBox(chat, to.toList(), subId) }

    /** Android's answer for the hand-over [index]. */
    fun answer(
        index: Int,
        code: Int,
    ) = runBlocking { world.sender.result(given[index].address, code, null) }

    fun draftRow(chat: String = GROUP) = runBlocking { world.dao.draft(chat) }

    fun sends(): List<SendRow> = runBlocking { world.dao.pictureSends() }

    fun state() = sends().single().state

    /** The rows of picture messages in the store: id and box number. */
    fun rows(): List<Pair<Long, Long>> =
        android.query("SELECT _id, msg_box FROM pdu ORDER BY _id").map { it.number("_id")!! to it.number("msg_box")!! }

    fun boxes() = rows().map { it.second }

    fun fileNames(): Set<String> = files.names().toSet()

    override fun close() {
        world.close()
        folder.delete()
    }
}
