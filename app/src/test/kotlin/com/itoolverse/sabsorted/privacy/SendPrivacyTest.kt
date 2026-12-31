// Sending: every way a text message is sent, kept or given back, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.fake.FakeMessageAlerts
import com.itoolverse.sabsorted.messaging.send.OutsideIntent
import com.itoolverse.sabsorted.messaging.send.Reply
import com.itoolverse.sabsorted.messaging.send.SendWorld
import com.itoolverse.sabsorted.messaging.send.UNDO_MS
import com.itoolverse.sabsorted.messaging.send.boxRead
import com.itoolverse.sabsorted.messaging.send.fromBox
import com.itoolverse.sabsorted.messaging.send.replyCall
import com.itoolverse.sabsorted.messaging.send.saveDraft
import com.itoolverse.sabsorted.messaging.send.toUriString
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val SENT_OK = -1
private const val REFUSED = 1
private const val DELIVERED = 0
private const val TEXT_EXTRA = "android.intent.extra.TEXT"
private const val RESPOND = "android.intent.action.RESPOND_VIA_MESSAGE"

/** A long text of two parts, with every mark in it. */
private val BODY = "$MARK_ALL " + "x".repeat(200)

/** A chat of one number is keyed by the number. */
private const val MARKED_CHAT = MARK_NUMBER

/**
 * The text of a send or a draft is in user.db, and an answer typed into an alert is in open_replies until it is
 * sent or kept.
 */
private fun mayHold(file: String) =
    when {
        file.startsWith("user.db") -> EVERY_MARK
        file.startsWith("open_replies") -> setOf(Mark.TEXT, Mark.NAME, Mark.CODE, Mark.NUMBER)
        else -> emptySet()
    }

/** One phone, its alerts of failed sends and what the person was told. */
private class Sending(
    private val watch: Watch,
    val trip: Trip,
) : AutoCloseable {
    val world = SendWorld()
    val problems = mutableListOf<AlertKey.Problem>()
    val chats = mutableListOf<String>()
    private val alerts =
        object : MessageAlerts by FakeMessageAlerts() {
            override fun problem(
                key: AlertKey.Problem,
                chatKey: String?,
            ) {
                problems += key
                chatKey?.let { chats += it }
            }
        }

    init {
        world.newFailedSends(alerts)
        world.radio.partLength = 100
        world.reports = true
        world.meanwhile = { trip.step() }
        // Android's store does not throw past the app's own store: a call that fails there is one refused.
        world.store.beforeCall = { call ->
            world.store.refused.clear()
            runCatching { world.point() }.onFailure { world.store.refused += call }
        }
    }

    val sender get() = world.sender

    fun send() = runBlocking { sender.fromBox(MARKED_CHAT, listOf(MARK_NUMBER), 1) }

    fun draft() = runBlocking { sender.saveDraft(sender.boxRead(), world.draftRow(BODY, MARKED_CHAT)) }

    fun last() = world.sends().last()

    /** What is on the phone now, outside the app's own records. */
    fun look(path: String) {
        trip.isArmed = false
        world.radio.handOvers.forEach { handOver ->
            (handOver.sent + handOver.delivered.orEmpty()).forEach {
                watch.look("request address: $path", it.toUriString())
            }
        }
        world.work.jobs.forEach { (name, request) -> watch.work(path, name, request) }
        watch.files(path, world.folderRoot, ::mayHold)
        watch.alerts(path, emptyList(), chats, problems.filter { it.id >= 0 })
        world.sureness.forEach { watch.look("told: $path", it) }
        trip.isArmed = true
    }

    override fun close() {
        trip.isArmed = false
        world.close()
    }
}

class SendPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    /** [path] with each of its calls failing in turn, then a start of a later process. */
    private fun everyWay(
        name: String,
        path: (Sending) -> Unit,
    ) = sweep { trip ->
        Sending(watch, trip).use { phone ->
            watch.leaving(name) { path(phone) }
            phone.look(name)
            trip.isArmed = false
            phone.world.restart()
            phone.world.newFailedSends(FakeMessageAlerts())
            trip.isArmed = true
            watch.leaving("$name, next start") { runBlocking { phone.sender.recover() } }
            watch.leaving("$name, wait over") { phone.world.waitRunsOut() }
            phone.look("$name, next start")
        }
    }

    private fun Sending.sent() {
        draft()
        send()
    }

    @Test
    fun `a send that is sent and delivered`() =
        everyWay("sent") {
            it.sent()
            it.look("sent, waiting")
            it.world.answer(0, SENT_OK)
            it.world.report(0, DELIVERED)
        }

    @Test
    fun `a send that is refused, and another try of it`() =
        everyWay("refused") {
            it.sent()
            it.world.answer(0, REFUSED)
            val send = it.last()
            runBlocking { it.sender.retry(send.id, null, send.attempt) }
        }

    @Test
    fun `a send of which nothing is heard`() =
        everyWay("unheard") {
            it.sent()
            it.world.waitRunsOut()
        }

    @Test
    fun `an undo, a time that is up and leaving the app`() {
        everyWay("undo") {
            it.world.undoMs = UNDO_MS
            it.sent()
            val id = it.last().id
            runBlocking { it.sender.undo(id) }
        }
        everyWay("time up") {
            it.world.undoMs = UNDO_MS
            it.sent()
            runBlocking {
                it.world.timers
                    .last()
                    .second()
            }
        }
        everyWay("left the app") {
            it.world.undoMs = UNDO_MS
            it.sent()
            runBlocking { it.sender.leftTheApp() }
        }
    }

    @Test
    fun `a draft, one of another app and a text handed in`() =
        everyWay("draft") {
            it.world.store.leaveDraft(MARK_NUMBER, BODY, 5)
            it.world.draft("$BODY first", MARKED_CHAT)
            runBlocking {
                it.sender.drafts.open(MARKED_CHAT)
                it.sender.drafts.appendFromOutside(MARKED_CHAT, listOf(MARK_NUMBER), BODY, "hand-$MARK_CODE-1")
            }
        }

    @Test
    fun `an answer from the call screen`() {
        everyWay("call screen") { phone ->
            phone.world.radio.takeOut(2)
            phone.call()
        }
        everyWay("call screen, two SIMs") { phone -> phone.call() }
    }

    private fun Sending.call() {
        val extras = mapOf<String, Any?>(TEXT_EXTRA to BODY)
        val outside = OutsideIntent(RESPOND, "smsto:$MARK_NUMBER", extras::get) { null }
        val call = replyCall(outside, false, world.radio.elapsed)
        watch.look("toString: call", call)
        watch.look("toString: intent", outside)
        runBlocking { world.newQuickReply().handle(call) {} }
    }

    @Test
    fun `a reply as the alerts ask for one`() =
        everyWay("reply") {
            val end = runBlocking { it.sender.reply(Reply(MARKED_CHAT, listOf(MARK_NUMBER), BODY, 1)) }
            watch.look("reply end", end)
        }
}
