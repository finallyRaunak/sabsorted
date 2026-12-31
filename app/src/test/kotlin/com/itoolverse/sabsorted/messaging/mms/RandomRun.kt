package com.itoolverse.sabsorted.messaging.mms

import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.Killed
import com.itoolverse.sabsorted.messaging.send.PICTURE_FAILED
import com.itoolverse.sabsorted.messaging.send.PICTURE_UNCLEAR
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.random.Random

private const val ACTS = 14
private const val SENT_BOX = 2L
private const val DEFINITE = PICTURE_FAILED - 11
private const val UNCLEAR = PICTURE_UNCLEAR - 4

/**
 * One group chat, in a random order: typing, attaching, taps to one and to the group, undo, timers, leaving,
 * other tries, results that are lost, late, doubled or contradict, and deaths, files, database, store, radio,
 * role and SIM that fail. A tap hands over once at most; every text and file stays in one place; no state says
 * more than the results; no send that may be tried again is without its file.
 */
internal class RandomRun(
    private val phone: PictureWorld,
    private val seed: Int,
) {
    private val random = Random(seed)
    private var acts = ""
    private var made = 0

    /** Texts and file names that were saved in the draft. */
    private val texts = mutableListOf<String>()
    private val files = mutableListOf<String>()

    private val given = HashMap<ResultAddress, MutableSet<Int>>()
    private val retries = HashMap<Long, Int>()
    private var sendTaps = 0

    fun play() {
        repeat(ACTS) {
            act()
            check()
        }
        heal()
        phone.restart()
        phone.world.waitRunsOut(LONG_AFTER_MS)
        phone.recover()
        check()
        // A start does not look at a row that is there: a damaged one is written anew by another try.
        unsent().forEach(::tapRetry)
        phone.world.waitRunsOut(LONG_AFTER_MS)
        check()
        phone.assertSettled(where())
    }

    private val choices: List<Pair<String, () -> Unit>> =
        listOf(
            "type" to ::type,
            "type" to ::type,
            "attach" to ::attach,
            "attach" to ::attach,
            "send" to ::send,
            "send" to ::send,
            "send" to ::send,
            "send" to ::send,
            "undo" to ::undo,
            "timer" to ::timer,
            "timer" to ::timer,
            "leave" to ::leave,
            "retry" to ::retry,
            "retry" to ::retry,
            "result" to ::result,
            "result" to ::result,
            "result" to ::result,
            "wait" to ::waitOut,
            "start" to ::start,
            "damage" to ::damage,
        )

    private fun act() {
        val (name, work) = choices.random(random)
        val failure = random.nextInt(FAILURES)
        acts += " $name/$failure"
        arm(failure)
        val isDead =
            try {
                work()
                false
            } catch (ignored: Killed) {
                true
            }
        heal()
        if (isDead) {
            acts += "+dead"
            handsNothingOver { phone.restart() }
        }
    }

    private fun arm(failure: Int) {
        when (failure) {
            1 -> {
                var calls = random.nextInt(4)
                phone.world.failsDatabaseCall = { calls-- == 0 }
            }

            2 -> {
                phone.refusesRows = true
            }

            3 -> {
                phone.files.failsWrites = true
            }

            4 -> {
                phone.files.failsReads = true
            }

            5 -> {
                phone.files.failsDeletes = true
            }

            6 -> {
                phone.throwsOnSend = true
            }

            7 -> {
                phone.world.store.hasAccess = false
            }

            8 -> {
                phone.world.radio.takeOut(1)
            }

            12 -> {
                phone.isCutOff = true
            }

            13 -> {
                phone.tables.refusedMessages = 1
            }

            14 -> {
                phone.tables.failsPartReads = true
            }

            9, 10, 11 -> {
                phone.world.dieAt = phone.world.points + 1 + random.nextInt(DEPTH)
            }
        }
    }

    private fun heal() {
        phone.world.failsDatabaseCall = { false }
        phone.world.dieAt = Int.MAX_VALUE
        phone.refusesRows = false
        phone.files.failsWrites = false
        phone.files.failsReads = false
        phone.files.failsDeletes = false
        phone.throwsOnSend = false
        phone.isCutOff = false
        phone.tables.refusedMessages = 0
        phone.tables.failsPartReads = false
        phone.world.store.hasAccess = true
        if (phone.world.radio
                .sims()
                .orEmpty()
                .none { it.subId == 1 }
        ) {
            phone.world.radio.active
                .add(
                    0,
                    com.itoolverse.sabsorted.messaging.send
                        .Sim(1, 0, "SIM one"),
                )
        }
    }

    private fun type() {
        val text = "t${made++}"
        val old = phone.draftRow()?.body.orEmpty()
        if (phone.draft(listOf(old, text).filter { it.isNotEmpty() }.joinToString("\n"))) texts += text
    }

    private fun attach() {
        val name = "f${made++}.jpg"
        if (phone.attach(photo(1 + random.nextInt(3_000)), name = name) is AttachEnd.Added) files += name
    }

    private fun send() {
        phone.choices = PictureChoices(undoMs = if (random.nextBoolean()) 5_000 else 0)
        sendTaps++
        val before = phone.given.size
        val to = if (random.nextInt(3) == 0) arrayOf(ASHA) else arrayOf(ASHA, RAVI)
        if (random.nextInt(4) == 0) type()
        // A message with no file to one person is not a picture message.
        phone.send(*to)
        assertTrue(where(), phone.given.size - before <= 1)
    }

    private fun waiting() = phone.sends().filter { it.state == SendState.UNDO_WAIT }

    private fun undo() {
        val send = waiting().randomOrNull(random) ?: return
        handsNothingOver { runBlocking { phone.sender.undo(send.id) } }
    }

    private fun leave() = handsNothingOver { runBlocking { phone.sender.leftTheApp() } }

    private fun timer() {
        if (phone.world.timers.isEmpty()) return
        phone.world.timers.shuffle(random)
        val before = phone.given.size
        phone.world.fire(lateMs = if (random.nextInt(5) == 0) 40_000 else 0)
        assertTrue(where(), phone.given.size - before <= 1)
    }

    private fun unsent() = phone.sends().filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }

    private fun retry() {
        tapRetry(unsent().randomOrNull(random) ?: return)
    }

    // A picture goes from the row of a send that did not go. The person taps "Try again", or does not, and a
    // success of an earlier try may then arrive for the damaged row.
    @Suppress("ReturnCount") // Nothing to damage, or nothing whose success could arrive.
    private fun damage() {
        val send = unsent().randomOrNull(random) ?: return
        phone.android.change("DELETE FROM part WHERE mid=${send.providerId ?: return} AND ct='image/jpeg'")
        if (random.nextBoolean()) {
            tapRetry(send)
        } else {
            deliver(phone.given.lastOrNull { it.address.send == send.id }?.address ?: return, RESULT_ACCEPTED)
        }
    }

    private fun tapRetry(send: SendRow) {
        retries.merge(send.id, 1, Int::plus)
        val before = phone.given.size
        // Two taps on the same button.
        runBlocking { repeat(2) { phone.sender.retry(send.id, null, send.attempt) } }
        assertTrue(where(), phone.given.size - before <= 1)
    }

    // Late, doubled, contradicting or never: of any hand-over, also of an earlier try.
    private fun result() {
        val address = phone.given.randomOrNull(random)?.address ?: return
        deliver(address, listOf(RESULT_ACCEPTED, DEFINITE, UNCLEAR).random(random))
    }

    private fun deliver(
        address: ResultAddress,
        code: Int,
    ) {
        given.getOrPut(address) { mutableSetOf() } += code
        handsNothingOver { runBlocking { phone.world.sender.result(address, code, null) } }
    }

    private fun waitOut() = handsNothingOver { phone.world.waitRunsOut(LONG_AFTER_MS) }

    private fun start() = handsNothingOver { phone.restart() }

    private fun handsNothingOver(work: () -> Unit) {
        val before = phone.given.size
        work()
        assertEquals("${where()}: handed over without a tap", before, phone.given.size)
    }

    private fun check() {
        val sends = phone.sends()
        val kept = sends.filter { it.state != SendState.DRAFT }
        val draft = phone.draftRow()
        val inDraft = attachmentsOf(draft?.attachmentFiles)
        val lines = draft?.body.orEmpty().split("\n") + kept.flatMap { it.body.orEmpty().split("\n") }
        texts.forEach { text -> assertEquals("${where()}: places of $text", 1, lines.count { it == text }) }
        val labels = (inDraft + kept.flatMap { attachmentsOf(it.attachmentFiles) }).map { it.label }
        files.forEach { name -> assertEquals("${where()}: places of $name", 1, labels.count { it == name }) }
        val there = phone.fileNames()
        assertTrue("${where()}: a drafted file is gone", inDraft.all { it.file in there })
        sends.forEach { check(it, there) }
        checkHandOvers()
        checkReleased(there)
    }

    /** The files of a sent message go only once a whole row in the sent box is recorded. */
    private fun checkReleased(there: Set<String>) {
        phone
            .sends()
            .filter { it.state == SendState.SENT || it.state == SendState.DELIVERED }
            .filter { it.pduFile !in there }
            .forEach { send ->
                val id = send.providerId
                val box = phone.rows().firstOrNull { it.first == id }?.second
                assertEquals("${where()}: released with no row in the sent box", SENT_BOX, box)
                val pictures = phone.android.query("SELECT _id FROM part WHERE mid=$id AND ct='image/jpeg'").size
                val attached = attachmentsOf(send.attachmentFiles).size
                assertEquals("${where()}: released with a row that is not whole", attached, pictures)
            }
    }

    private fun check(
        send: SendRow,
        there: Set<String>,
    ) {
        val answers = phone.given.filter { it.address.send == send.id }.map { given[it.address].orEmpty() }
        when (send.state) {
            SendState.SENT, SendState.DELIVERED -> {
                assertTrue("${where()}: sent with no success", answers.any { RESULT_ACCEPTED in it })
            }

            SendState.FAILED -> {
                assertTrue("${where()}: says not sent", answers.all { DEFINITE in it })
                assertTrue("${where()}: says not sent after success", answers.none { it == setOf(RESULT_ACCEPTED) })
                assertTrue("${where()}: no file to try again", send.pduFile in there)
            }

            else -> {
                assertTrue("${where()}: no file for ${send.state}", send.pduFile in there)
            }
        }
    }

    private fun checkHandOvers() {
        val addresses = phone.given.map { it.address }
        assertEquals("${where()}: an attempt twice", addresses.size, addresses.toSet().size)
        addresses.groupBy { it.send }.forEach { (send, all) ->
            assertTrue("${where()}: more hand-overs than taps", all.size <= 1 + (retries[send] ?: 0))
        }
        assertTrue("${where()}: more messages than taps", addresses.map { it.send }.toSet().size <= sendTaps)
    }

    private fun where() = "seed $seed:$acts"
}

private const val FAILURES = 20
private const val DEPTH = 40
