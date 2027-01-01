// A picture message is attached, sent, undone and tried again, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.mms.Picked
import com.itoolverse.sabsorted.messaging.mms.PictureChoices
import com.itoolverse.sabsorted.messaging.mms.PictureWorld
import com.itoolverse.sabsorted.messaging.mms.RAVI
import com.itoolverse.sabsorted.messaging.mms.TextPick
import com.itoolverse.sabsorted.messaging.mms.askedOf
import com.itoolverse.sabsorted.messaging.mms.photo
import com.itoolverse.sabsorted.messaging.send.UNDO_MS
import com.itoolverse.sabsorted.messaging.send.boxRead
import com.itoolverse.sabsorted.messaging.send.saveDraft
import com.itoolverse.sabsorted.messaging.send.toUriString
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream

private const val SENT_OK = -1
private const val REFUSED = 1
private val PICTURE_NAME = "$MARK_NAME $MARK_CODE $MARK_NUMBER.jpg"
private val CHAT = "$MARK_NUMBER,$RAVI"
private val TO = listOf(MARK_NUMBER, RAVI)

// The made-up store and files of sending, which the app's own never throw from: they are failed beneath, in
// Android's tables and on the disk.
private fun isStandIn() =
    isStandInFor(
        "PictureWorld.kt",
        setOf("rows", "outboxRows", "insertDraft", "fill", "setBox", "delete", "read", "copy"),
    )

class PictureSendPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private val failed = NotedProblems()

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

    /** Android's answer, for a message that got as far as the hand-over. */
    private fun PictureWorld.answered(code: Int) {
        if (given.isNotEmpty()) answer(0, code)
    }

    private fun watched(phone: PictureWorld) {
        phone.world.newFailedSends(failed)
        watch.always { path ->
            phone.given.forEach { watch.look("request address: $path", it.address.toUriString()) }
            phone.world.work.asked
                .forEach { (name, request) -> watch.work(path, name, request) }
            watch.alerts(path, emptyList(), failed.chats, failed.keys.filter { it.id >= 0 })
        }
    }

    private fun everyWay(
        name: String,
        atLeast: Int,
        reached: (PictureWorld) -> Boolean,
        path: (PictureWorld) -> Unit,
    ) = watch.sweep(atLeast) { trip ->
        PictureWorld().use { phone ->
            failed.keys.clear()
            failed.chats.clear()
            watched(phone)
            phone.world.meanwhile = { if (!isStandIn()) trip.step() }
            phone.world.store.refusesInstead { phone.world.point() }
            phone.android.beforeCall = { trip.step() }
            phone.tables.beforeCall = { trip.step() }
            val disk = { call: String, file: File -> broken(trip, call, file) }
            phone.files.disk = disk
            watch.leaving(name, mayPass = true) { path(phone) }
            trip.isArmed = false
            if (!trip.isHit) {
                val state = "${phone.sends().map { it.state }}, ${phone.given.size} handed over"
                assertTrue("$name did not get there: $state", reached(phone))
            }
            phone.restart(recovers = false)
            phone.files.disk = disk
            phone.world.newFailedSends(failed)
            trip.isArmed = true
            watch.leaving("$name, next start", mayPass = true) { phone.recover() }
            watch.leaving("$name, wait over", mayPass = true) { phone.world.waitRunsOut() }
        }
    }

    private val givenBack: (PictureWorld) -> Boolean = { it.given.isEmpty() && it.sends().isEmpty() }

    @Test
    fun `sent`() =
        everyWay("picture sent", 62, { it.given.size == 1 && it.state() == SendState.SENT }) {
            it.sendMarked()
            it.answered(SENT_OK)
        }

    @Test
    fun `refused, and tried again`() =
        everyWay("picture refused", 75, { it.given.size == 2 }) {
            it.sendMarked()
            it.answered(REFUSED)
            it.sends().singleOrNull()?.let { send ->
                watch.look("start", runBlocking { it.sender.retry(send.id, null, send.attempt) })
            }
        }

    @Test
    fun `a picked file whose app throws, and a folder that takes none`() {
        val faults =
            listOf(IOException(MARK_ALL), SecurityException(MARK_ALL), IllegalStateException(MARK_ALL)).map(::forced)
        faults.forEach { fault ->
            // What the app of a picked file throws could name the file.
            watch.leaving("asked: ${fault.javaClass.simpleName}") {
                val answer = askedOf("content://media/$MARK_NUMBER", "com.itoolverse.sabsorted") { throw fault }
                watch.look("asked", answer)
            }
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
                    watch.leaving("picked: ${fault.javaClass.simpleName}", mayPass = true) {
                        val end = runBlocking { phone.attachments.attach(CHAT, TO, picked, 1, emptySet()) }
                        watch.look("toString: attached", end)
                    }
                }
                watch.after("picked")
            }
        }
    }

    @Test
    fun `undone, and the app left`() {
        everyWay("picture undone", 46, givenBack) {
            it.choices = PictureChoices(undoMs = UNDO_MS)
            it.sendMarked()
            it.sends().singleOrNull()?.let { send -> runBlocking { it.sender.undo(send.id) } }
        }
        everyWay("picture, app left", 46, givenBack) {
            it.choices = PictureChoices(undoMs = UNDO_MS)
            it.sendMarked()
            runBlocking { it.sender.leftTheApp() }
        }
    }
}
