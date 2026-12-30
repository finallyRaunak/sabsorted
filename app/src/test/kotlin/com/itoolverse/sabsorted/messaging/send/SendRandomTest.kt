package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val SEEDS = 220
private const val ACTS = 12
private val PEOPLE = listOf(CHAT, "+910000000002", "+910000000003")

/**
 * One chat, in a random order: typing, box saves that arrive late, taps, undo, timers, leaving, other tries, and
 * calls of user.db, the store and the radio that fail. After each act every text ever typed is in one place.
 */
class SendRandomTest {
    @Test
    fun everyTextStaysInOnePlaceAndGoesOnlyByATap() {
        repeat(SEEDS) { seed -> SendWorld().use { Run(it, seed).play() } }
    }

    private class Save(
        val mark: Long,
        val text: String,
    )

    private class Run(
        private val world: SendWorld,
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private val typed = mutableListOf<String>()
        private var box = emptyList<String>()

        /** The draft as the box last saw it: when it differs, the box loads it before anything is typed. */
        private var loaded = ""
        private var late: Save? = null

        /** Texts taken back by Undo or by leaving, and not sent again since. */
        private val takenBack = mutableSetOf<String>()

        /** How many times each send may have been handed over. */
        private val taps = HashMap<Long, Int>()
        private var acts = ""

        fun play() {
            repeat(ACTS) {
                act()
                check()
            }
            // The end of every wait; a third of the runs, for the time it takes.
            if (seed % WAITED_OUT == 0) world.startAgainAndWaitItOut(where())
        }

        // Sends and undos come most often, so that several wait at once.
        private val choices: List<Pair<String, (Int) -> Unit>> =
            listOf(
                "type" to { _ -> type() },
                "read" to { _ -> read() },
                "read" to { _ -> read() },
                "late" to { _ -> deliver() },
                "send" to ::send,
                "send" to ::send,
                "send" to ::send,
                "undo" to ::undo,
                "undo" to ::undo,
                "timer" to ::timer,
                "leave" to ::leave,
                "retry" to ::retry,
                "result" to ::result,
                "result" to ::result,
                "wait" to { _ -> world.waitRunsOut() },
            )

        private fun act() {
            val failure = random.nextInt(FAILURES)
            val (name, run) = choices.random(random)
            acts += " $name/$failure"
            run(failure)
            world.failsDatabaseCall = { false }
            world.store.refused.clear()
            world.radio.throwsAfterRecording = false
        }

        private fun arm(failure: Int) {
            when (failure) {
                1, 2, 3 -> {
                    var calls = random.nextInt(3)
                    world.failsDatabaseCall = { calls-- == 0 }
                }

                4 -> {
                    world.store.refused += StoreCall.entries[random.nextInt(StoreCall.entries.size)]
                }

                5 -> {
                    world.radio.throwsAfterRecording = true
                }
            }
        }

        private fun draftLines() = world.draftText()?.split("\n").orEmpty()

        // A box save arrives before a later one, and the screen then shows what is stored.
        private fun load() {
            deliver()
            val draft = world.draftText().orEmpty()
            if (draft != loaded) {
                box = draftLines()
                loaded = draft
            }
        }

        private fun type() {
            load()
            val text = "t${typed.size}"
            typed += text
            box = box + text
            save()
        }

        private fun save() {
            val text = box.joinToString("\n")
            if (runBlocking { world.sender.saveDraft(world.sender.boxRead(), world.draftRow(text)) }) loaded = text
        }

        /** A save that is under way and will arrive later, with what the box holds now. */
        private fun read() {
            if (late != null) return
            // The screen shows the stored draft before it reads its box again.
            load()
            late = Save(world.sender.boxRead(), box.joinToString("\n"))
        }

        private fun deliver() {
            val save = late ?: return
            late = null
            runBlocking { world.sender.saveDraft(save.mark, world.draftRow(save.text)) }
        }

        private fun send(failure: Int) {
            load()
            if (box.isEmpty()) type()
            save()
            read()
            val texts = box
            val before = world.radio.handOvers.size
            arm(failure)
            val to = PEOPLE.take(1 + random.nextInt(PEOPLE.size))
            world.undoMs = if (random.nextInt(4) > 0) UNDO_MS else 0
            val start = runBlocking { world.sender.fromBox(CHAT, to, 1) }
            world.failsDatabaseCall = { false }
            takenBack -= texts.toSet()
            val ids =
                when (start) {
                    is SendStart.Waiting -> start.sendIds
                    is SendStart.HandedOver -> start.sendIds
                    is SendStart.NotSent -> start.sendIds
                    else -> emptyList()
                }
            ids.forEach { taps[it] = 1 }
            if (ids.isNotEmpty()) {
                box = emptyList()
                loaded = ""
            }
            assertTrue(where(), world.radio.handOvers.size - before <= to.size)
        }

        private fun waiting() = world.sends().filter { it.state == SendState.UNDO_WAIT }

        private fun undo(failure: Int) {
            val send = waiting().randomOrNull(random) ?: return
            val texts = send.body.orEmpty().split("\n")
            arm(failure)
            handsNothingOver { world.sender.undo(send.id) }
            takenBack += texts
        }

        private fun leave(failure: Int) {
            val texts = waiting().flatMap { it.body.orEmpty().split("\n") }
            arm(failure)
            handsNothingOver { world.sender.leftTheApp() }
            takenBack += texts
        }

        private fun handsNothingOver(work: suspend () -> Unit) {
            val before = world.radio.handOvers.size
            runBlocking { work() }
            assertEquals(where(), before, world.radio.handOvers.size)
        }

        private fun timer(failure: Int) {
            if (world.timers.isEmpty()) return
            val before = world.radio.handOvers.size
            // Any of them: an older one may be for a send that is gone.
            world.timers.shuffle(random)
            arm(failure)
            world.fire()
            val sent =
                world.radio.handOvers
                    .drop(before)
                    .flatMap { it.parts.joinToString("").split("\n") }
            assertTrue("${where()}: sent after it was taken back", sent.none { it in takenBack })
        }

        private fun retry(failure: Int) {
            val send =
                world
                    .sends()
                    .filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
                    .randomOrNull(random) ?: return
            takenBack -=
                send.body
                    .orEmpty()
                    .split("\n")
                    .toSet()
            val before = world.radio.handOvers.size
            arm(failure)
            // Two taps on the same button.
            runBlocking { repeat(2) { world.sender.retry(send.id, null, send.attempt) } }
            assertTrue(where(), world.radio.handOvers.size - before <= 1)
            taps.merge(send.id, 1, Int::plus)
        }

        // Late, doubled or never: any part of any hand-over, also of an earlier try.
        private fun result(failure: Int) {
            val address =
                world.radio.handOvers
                    .randomOrNull(random)
                    ?.sent
                    ?.random(random) ?: return
            val code = if (random.nextBoolean()) RESULT_ACCEPTED else 1
            val stored = world.storedResults()
            arm(failure)
            handsNothingOver { world.sender.result(address, code, null) }
            world.failsDatabaseCall = { false }
            world.assertKept(where(), stored)
        }

        private fun check() {
            world.failsDatabaseCall = { false }
            val sends = world.sends()
            val inDraft = draftLines()
            val messages = sends.filter { it.state != SendState.DRAFT }.distinctBy { it.operationId }
            val inSends = messages.flatMap { it.body.orEmpty().split("\n") }
            val dates = sends.map { it.messageDateMs }.toSet()
            val loose =
                world.store.rows.values
                    .filter { it.dateMs !in dates }
                    .distinctBy { it.dateMs }
                    .flatMap { it.body.split("\n") }
            // What the box holds and no save has reached is still on the screen.
            val unsaved = box.filter { it !in inDraft && it !in inSends && it !in loose }
            val places = (inDraft + inSends + loose + unsaved).groupingBy { it }.eachCount()
            typed.forEach { assertEquals("${where()}: places of $it", 1, places[it] ?: 0) }
            world.radio.handOvers
                .groupingBy { it.sent.first().send }
                .eachCount()
                .forEach { (id, count) -> assertTrue("${where()}: sent twice", count <= (taps[id] ?: 1)) }
        }

        private fun where() = "seed $seed:$acts"
    }

    private companion object {
        const val FAILURES = 9
        const val WAITED_OUT = 6
    }
}
