// Sending: every way a text message is sent, kept or given back, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.user.SendState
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
import org.junit.Assert.assertTrue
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

/** One phone, the alerts of its failed sends and what the person was told. */
private class Sending(
    private val watch: Watch,
    val trip: Trip,
) : AutoCloseable {
    val world = SendWorld()
    val failed = NotedProblems()

    init {
        world.newFailedSends(failed)
        world.radio.partLength = 100
        world.reports = true
        world.meanwhile = { trip.step() }
        // Android's store does not throw past the app's own store: a call that fails there is one refused.
        world.store.refusesInstead { world.point() }
        watch.always { path ->
            world.radio.handOvers.forEach { handOver ->
                (handOver.sent + handOver.delivered.orEmpty()).forEach {
                    watch.look("request address: $path", it.toUriString())
                }
            }
            world.work.asked.forEach { (name, request) -> watch.work(path, name, request) }
            watch.alerts(path, emptyList(), failed.chats, failed.keys.filter { it.id >= 0 })
        }
    }

    val sender get() = world.sender

    val handOvers get() = world.radio.handOvers

    fun send() = runBlocking { sender.fromBox(MARKED_CHAT, listOf(MARK_NUMBER), 1) }

    fun draft() = runBlocking { sender.saveDraft(sender.boxRead(), world.draftRow(BODY, MARKED_CHAT)) }

    fun hasDraft() = world.draftText(MARKED_CHAT) != null

    /** Android's answer, for a send that got as far as the hand-over. */
    fun answer(code: Int) {
        if (handOvers.isNotEmpty()) world.answer(0, code)
    }

    override fun close() {
        trip.isArmed = false
        world.close()
    }
}

class SendPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    /**
     * [path] with each of its calls failing in turn, then a start of a later process. With none failing, [reached]
     * has to be true of what is on the phone.
     */
    private fun everyWay(
        name: String,
        atLeast: Int,
        reached: (Sending) -> Boolean,
        path: (Sending) -> Unit,
    ) = watch.sweep(atLeast) { trip ->
        Sending(watch, trip).use { phone ->
            watch.leaving(name, mayPass = true) { path(phone) }
            trip.isArmed = false
            if (!trip.isHit) {
                val state = "${phone.world.states()}, ${phone.handOvers.size} handed over, ${phone.failed.keys}"
                assertTrue("$name did not get there: $state", reached(phone))
            }
            phone.world.restart()
            phone.world.newFailedSends(phone.failed)
            trip.isArmed = true
            watch.leaving("$name, next start", mayPass = true) { runBlocking { phone.sender.recover() } }
            watch.leaving("$name, wait over", mayPass = true) { phone.world.waitRunsOut() }
        }
    }

    private fun Sending.sent() {
        draft()
        send()
    }

    private val handedOver: (Sending) -> Boolean = { it.handOvers.size == 1 }

    private val givenBack: (Sending) -> Boolean = {
        it.handOvers.isEmpty() && it.world.sends().isEmpty() &&
            it.hasDraft()
    }

    @Test
    fun `a send that is sent and delivered`() =
        everyWay("sent", 64, { it.world.states() == listOf(SendState.DELIVERED) }) {
            it.sent()
            watch.look("states", it.world.states())
            it.answer(SENT_OK)
            if (it.handOvers.isNotEmpty()) it.world.report(0, DELIVERED)
        }

    @Test
    fun `a send that is refused, and another try of it`() =
        everyWay("refused", 70, { it.handOvers.size == 2 }) {
            it.sent()
            it.answer(REFUSED)
            it.world.sends().lastOrNull()?.let { send ->
                runBlocking { it.sender.retry(send.id, null, send.attempt) }
            }
        }

    @Test
    fun `a send of which nothing is heard`() =
        everyWay("unheard", 37, { it.world.states() == listOf(SendState.UNKNOWN) }) {
            it.sent()
            it.world.waitRunsOut()
        }

    @Test
    fun `an undo, a time that is up and leaving the app`() {
        everyWay("undo", 27, givenBack) {
            it.world.undoMs = UNDO_MS
            it.sent()
            it.world
                .sends()
                .lastOrNull()
                ?.let { send -> runBlocking { it.sender.undo(send.id) } }
        }
        everyWay("time up", 40, handedOver) {
            it.world.undoMs = UNDO_MS
            it.sent()
            if (it.world.timers.isNotEmpty()) it.world.fire()
        }
        everyWay("left the app", 27, givenBack) {
            it.world.undoMs = UNDO_MS
            it.sent()
            runBlocking { it.sender.leftTheApp() }
        }
    }

    @Test
    fun `a draft, one of another app and a text handed in`() =
        everyWay("draft", 11, {
            it.world
                .draftText(MARKED_CHAT)
                .orEmpty()
                .endsWith(BODY)
        }) {
            it.world.store.leaveDraft(MARK_NUMBER, BODY, 5)
            it.world.draft("$BODY first", MARKED_CHAT)
            runBlocking {
                it.sender.drafts.open(MARKED_CHAT)
                it.sender.drafts.appendFromOutside(MARKED_CHAT, listOf(MARK_NUMBER), BODY, "hand-$MARK_CODE-1")
            }
        }

    @Test
    fun `an answer from the call screen`() {
        everyWay("call screen", 33, handedOver) { phone ->
            phone.world.radio.takeOut(2)
            phone.call()
        }
        // Two SIMs and none named: kept as a failed send, and the person is asked.
        everyWay(
            "call screen, two SIMs",
            17,
            { it.handOvers.isEmpty() && it.world.states() == listOf(SendState.FAILED) },
        ) {
            it.call()
        }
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
        everyWay("reply", 31, handedOver) {
            val end = runBlocking { it.sender.reply(Reply(MARKED_CHAT, listOf(MARK_NUMBER), BODY, 1)) }
            watch.look("reply end", end)
        }
}
