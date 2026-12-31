// A picture message is attached, sent, undone and tried again, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.mms.Picked
import com.itoolverse.sabsorted.messaging.mms.PictureWorld
import com.itoolverse.sabsorted.messaging.mms.RAVI
import com.itoolverse.sabsorted.messaging.mms.TextPick
import com.itoolverse.sabsorted.messaging.mms.photo
import com.itoolverse.sabsorted.messaging.send.UNDO_MS
import com.itoolverse.sabsorted.messaging.send.boxRead
import com.itoolverse.sabsorted.messaging.send.saveDraft
import com.itoolverse.sabsorted.messaging.send.toUriString
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.io.InputStream

private const val SENT_OK = -1
private const val REFUSED = 1
private val PICTURE_NAME = "$MARK_NAME $MARK_CODE $MARK_NUMBER.jpg"
private val CHAT = "$MARK_NUMBER,$RAVI"
private val TO = listOf(MARK_NUMBER, RAVI)

/** user.db, and the files of the picture message that is being sent. */
private fun mayHold(file: String) =
    if (file.startsWith("user.db") || file.startsWith("send/")) EVERY_MARK else emptySet()

// The store and the files of sending.
private fun isStandIn() =
    isStandInFor(
        "PictureWorld.kt",
        setOf("rows", "outboxRows", "insertDraft", "fill", "setBox", "delete", "read", "copy"),
    )

class PictureSendPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private val chats = mutableListOf<String>()
    private val alerts =
        object : MessageAlerts by FakeMessageAlerts() {
            override fun problem(
                key: com.itoolverse.sabsorted.messaging.alert.AlertKey.Problem,
                chatKey: String?,
            ) {
                chatKey?.let { chats += it }
            }
        }

    private fun PictureWorld.sendMarked() {
        val pick = TextPick(photo(4000), "image/jpeg", PICTURE_NAME)
        val attached = runBlocking { attachments.attach(CHAT, TO, pick, 1, emptySet()) }
        watch.look("toString: attached", attached)
        runBlocking {
            val row = world.draftRow(MARK_ALL, CHAT).copy(recipients = TO.joinToString("\n"))
            // The draft keeps the file it has.
            val kept = world.dao.draft(CHAT)
            world.sender.saveDraft(world.sender.boxRead(), row.copy(attachmentFiles = kept?.attachmentFiles))
        }
        watch.look("start", send(MARK_NUMBER, RAVI, chat = CHAT))
    }

    private fun look(
        path: String,
        phone: PictureWorld,
    ) {
        phone.given.forEach { watch.look("request address: $path", it.address.toUriString()) }
        phone.world.work.jobs
            .forEach { (name, request) -> watch.work(path, name, request) }
        phone.fileNames().forEach { watch.look("file name: $path", it) }
        watch.files(
            path,
            phone.files
                .file("any")
                .parentFile!!
                .parentFile!!,
            ::mayHold,
        )
        watch.files(path, phone.world.folderRoot, ::mayHold)
        watch.alerts(path, emptyList(), chats)
        chats.clear()
    }

    private fun everyWay(
        name: String,
        path: (PictureWorld) -> Unit,
    ) = sweep { trip ->
        PictureWorld().use { phone ->
            phone.world.newFailedSends(alerts)
            phone.world.meanwhile = { if (!isStandIn()) trip.step() }
            phone.world.store.beforeCall = {}
            watch.leaving(name) { path(phone) }
            trip.isArmed = false
            look(name, phone)
            phone.restart(recovers = false)
            phone.world.newFailedSends(alerts)
            trip.isArmed = true
            watch.leaving("$name, next start") { phone.recover() }
            watch.leaving("$name, wait over") { phone.world.waitRunsOut() }
            trip.isArmed = false
            look("$name, next start", phone)
        }
    }

    @Test
    fun `sent`() =
        everyWay("picture sent") {
            it.sendMarked()
            it.answer(0, SENT_OK)
        }

    @Test
    fun `refused, and tried again`() =
        everyWay("picture refused") {
            it.sendMarked()
            it.answer(0, REFUSED)
            val send = it.sends().single()
            watch.look("start", runBlocking { it.sender.retry(send.id, null, send.attempt) })
        }

    @Test
    fun `a picked file whose app throws, and a folder that takes none`() {
        listOf(IOException(MARK_ALL), SecurityException(MARK_ALL), IllegalStateException(MARK_ALL)).forEach { fault ->
            PictureWorld().use { phone ->
                val opening =
                    object : Picked {
                        override val type = "image/jpeg"
                        override val name = PICTURE_NAME

                        override fun open(): InputStream = throw fault
                    }
                val reading =
                    object : Picked by opening {
                        override fun open() =
                            object : InputStream() {
                                override fun read(): Int = throw fault
                            }
                    }
                listOf(opening, reading).forEach { picked ->
                    watch.leaving("picked: ${fault.javaClass.simpleName}") {
                        val end = runBlocking { phone.attachments.attach(CHAT, TO, picked, 1, emptySet()) }
                        watch.look("toString: attached", end)
                    }
                }
                look("picked", phone)
            }
        }
    }

    @Test
    fun `undone, and the app left`() {
        everyWay("picture undone") {
            it.world.undoMs = UNDO_MS
            it.sendMarked()
            val id = it.sends().single().id
            runBlocking { it.sender.undo(id) }
        }
        everyWay("picture, app left") {
            it.world.undoMs = UNDO_MS
            it.sendMarked()
            runBlocking { it.sender.leftTheApp() }
        }
    }
}
