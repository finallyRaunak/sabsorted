package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private val SEEDS = 0 until 200
private const val ACTS = 16

/**
 * One chat on one phone, in a random order: typing and erasing, saves that arrive late and out of order, sends,
 * undo, leaving, text from outside, drafts of another app, ends of the process, failing writes, and SIMs taken
 * out and put back. A text is a line of its own, so that each can be followed.
 */
class DraftRandomTest {
    @Test
    fun noTextIsLostOrComesBackAndNoSimIsSwitched() {
        SEEDS.forEach { seed -> SendWorld().use { Run(it, seed).play() } }
    }

    private class Box(
        val lines: List<String> = emptyList(),
        val seen: Long = 0,
        val fromStore: StoreDraft? = null,
    ) {
        fun with(lines: List<String>) = Box(lines, seen, fromStore)

        fun text() = lines.joinToString("\n")
    }

    private class Save(
        val box: Box,
        val version: Long,
    )

    private class Run(
        private val world: SendWorld,
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private var box = Box()

        /** What the box held when it was last loaded or saved. */
        private var clean = ""
        private val late = mutableListOf<Save>()
        private var count = 0

        private val all = mutableSetOf<String>()

        /** Texts that have been somewhere that outlives the process, and were not erased. */
        private val kept = mutableSetOf<String>()

        /** Texts that have been in our draft, in a send or in a row of ours. */
        private val wasOurs = mutableSetOf<String>()

        /** The SIM last chosen in the chat: id and slot. Only a tap may change it. */
        private var chosen: Pair<Int, Int>? = null
        private var tapped: Int? = null
        private val simOf = HashMap<Long, Int>()
        private val taken = mutableListOf<Sim>()
        private var nextCard = 3
        private var seenHandOvers = 0
        private var acts = ""

        private val choices: List<Pair<String, () -> Unit>> =
            listOf(
                "type" to ::type,
                "type" to ::type,
                "erase" to ::erase,
                "read" to ::read,
                "late" to ::deliver,
                "late" to ::deliver,
                "open" to ::load,
                "send" to ::send,
                "send" to ::send,
                "send" to ::send,
                "undo" to ::undo,
                "timer" to ::timer,
                "leave" to ::leave,
                "retry" to ::retry,
                "result" to ::result,
                "result" to ::result,
                "outside" to ::outside,
                "theirs" to ::theirs,
                "sim" to ::changeSims,
                "choose" to ::choose,
                "die" to ::die,
            )

        fun play() {
            repeat(ACTS) {
                act()
                check()
            }
        }

        private fun act() {
            val (name, run) = choices.random(random)
            val failure = random.nextInt(FAILURES)
            acts += " $name/$failure"
            // Time passes; no two messages of one chat are written in the same millisecond.
            world.now += 1_000
            arm(failure)
            try {
                run()
            } catch (_: Killed) {
                startAgain()
            }
            world.dieAt = Int.MAX_VALUE
            world.failsDatabaseCall = { false }
            world.failsFiles = false
            world.store.refused.clear()
            world.store.hasAccess = true
            world.radio.throwsAfterRecording = false
            world.radio.simsUnknown = false
        }

        private fun arm(failure: Int) {
            when (failure) {
                1, 2 -> {
                    var calls = random.nextInt(4)
                    world.failsDatabaseCall = { calls-- == 0 }
                }

                3 -> {
                    world.store.refused += StoreCall.entries[random.nextInt(StoreCall.entries.size)]
                }

                4 -> {
                    world.radio.throwsAfterRecording = true
                }

                5 -> {
                    world.failsFiles = true
                }

                6 -> {
                    world.store.hasAccess = false
                }

                7 -> {
                    world.dieAt = world.points + 1 + random.nextInt(12)
                }

                8 -> {
                    world.radio.simsUnknown = true
                }
            }
        }

        private fun startAgain() {
            world.restart()
            world.failsDatabaseCall = { false }
            world.failsFiles = false
            box = Box()
            clean = ""
            late.clear()
            runBlocking { world.sender.recover() }
            // A screen that opens a chat shows its draft.
            load()
        }

        private fun die() = startAgain()

        private fun next() = "t${count++}".also { all += it }

        private fun save(
            what: Box,
            version: Long = world.sender.drafts.boxRead(),
            isForSend: Boolean = false,
        ): SaveEnd =
            runBlocking {
                val text =
                    BoxText(
                        CHAT,
                        listOf(CHAT),
                        what.text(),
                        seen = what.seen,
                        fromStore = what.fromStore,
                        isForSend = isForSend,
                    )
                world.sender.drafts.save(text, version)
            }

        /** The screen saves what was typed, and then shows what is stored. */
        private fun load() {
            if (box.text() != clean && save(box) != SaveEnd.SAVED) return
            clean = box.text()
            // A box whose draft cannot be read keeps what it shows.
            val read = runCatching { runBlocking { world.sender.drafts.open(CHAT) } }
            if (read.exceptionOrNull() is DatabaseUnavailable) return
            val shown = read.getOrThrow()
            val lines = shown?.body?.split("\n").orEmpty()
            box = Box(lines, shown?.seen ?: 0, shown?.fromStore)
            clean = box.text()
        }

        // Not always loaded first: the screen can be behind what is stored.
        private fun type() {
            if (random.nextBoolean()) load()
            box = box.with(box.lines + next())
            if (random.nextInt(3) > 0 && save(box) == SaveEnd.SAVED) clean = box.text()
        }

        private fun erase() {
            load()
            if (box.lines.isEmpty()) return
            val gone = if (random.nextBoolean()) box.lines else listOf(box.lines.random(random))
            box = box.with(box.lines - gone.toSet())
            // The person's own wish, whether or not it can be saved.
            kept -= gone.toSet()
            all -= gone.toSet()
            if (save(box) == SaveEnd.SAVED) clean = box.text()
        }

        private fun read() {
            late += Save(box, world.sender.drafts.boxRead())
        }

        private fun deliver() {
            if (late.isEmpty()) return
            val one = late.removeAt(random.nextInt(late.size))
            save(one.box, one.version)
        }

        private fun simToUse(): Int? {
            val answer = runBlocking { world.sender.simFor(CHAT) }
            val there = chosen?.let { (id, slot) -> world.radio.active.any { it.subId == id && it.slot == slot } }
            if (there == false) assertTrue("${where()}: $answer", answer !is SimAnswer.Use)
            if (world.radio.simsUnknown) assertNotEquals(where(), SimAnswer.Gone, answer)
            if (answer is SimAnswer.Use && there == true) assertEquals(where(), chosen?.first, answer.subId)
            if (answer is SimAnswer.Use) return answer.subId
            // The person picks one, or walks away.
            return world.radio.active
                .randomOrNull(random)
                ?.takeIf { random.nextBoolean() }
                ?.subId
        }

        private fun send() {
            load()
            if (box.lines.isEmpty()) {
                box = box.with(listOf(next()))
            }
            if (save(box, isForSend = true) != SaveEnd.SAVED) return
            clean = box.text()
            val sim = simToUse() ?: return
            read()
            world.undoMs = if (random.nextBoolean()) UNDO_MS else 0
            tapped = sim
            val start = runBlocking { world.sender.fromBox(CHAT, listOf(CHAT), sim, box.seen) }
            val isGone =
                start is SendStart.Waiting || start is SendStart.HandedOver || start is SendStart.NotSent ||
                    start == SendStart.GivenBack
            // The screen empties its box at the tap, and shows a draft given back when it reads it.
            if (isGone) {
                box = Box()
                clean = ""
            }
        }

        private fun waiting() = world.sends().filter { it.state == SendState.UNDO_WAIT }

        private fun undo() {
            val send = waiting().randomOrNull(random) ?: return
            runBlocking { world.sender.undo(send.id) }
        }

        private fun leave() = runBlocking { world.sender.leftTheApp() }

        private fun timer() {
            if (world.timers.isNotEmpty()) world.fire()
        }

        private fun retry() {
            val send =
                world
                    .sends()
                    .filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
                    .randomOrNull(random) ?: return
            val picked =
                world.radio.active
                    .randomOrNull(random)
                    ?.subId
                    ?.takeIf { random.nextBoolean() }
            simOf[send.id] = picked ?: checkNotNull(send.simSubId)
            tapped = picked
            val isHanded = runBlocking { world.sender.retry(send.id, picked, send.attempt) }
            if (!isHanded) tapped = null
        }

        private fun result() {
            val address =
                world.radio.handOvers
                    .randomOrNull(random)
                    ?.sent
                    ?.random(random) ?: return
            val code = if (random.nextBoolean()) RESULT_ACCEPTED else 1
            runBlocking { world.sender.result(address, code, null) }
        }

        private fun outside() {
            val text = next()
            val isSaved = runBlocking { world.sender.drafts.appendFromOutside(CHAT, listOf(CHAT), text) }
            if (isSaved) kept += text else all -= text
        }

        // Only while nothing of ours covers it, so that it is one the person can see.
        private fun theirs() {
            val isCovered =
                world.draftText() != null ||
                    world.store.rows.values
                        .any { it.box == MessageBox.DRAFT }
            // With text in the box the other app's draft would not be the one the person sees.
            if (isCovered || box.lines.isNotEmpty()) return
            val text = next()
            world.store.leaveDraft(CHAT, text, world.now + count)
            kept += text
            load()
        }

        private fun changeSims() {
            val active = world.radio.active
            when (random.nextInt(4)) {
                0 -> active.randomOrNull(random)?.let { taken += it.also(active::remove) }

                1 -> taken.removeLastOrNull()?.let { card -> putIn(card) }

                // Another card in a tray.
                2 -> putIn(Sim(nextCard++, random.nextInt(2), null))

                // The same card in the other tray.
                else -> active.randomOrNull(random)?.let { card -> putIn(Sim(card.subId, 1 - card.slot, null)) }
            }
        }

        private fun putIn(card: Sim) {
            val active = world.radio.active
            taken += active.filter { it.slot == card.slot && it.subId != card.subId }
            active.removeAll { it.slot == card.slot || it.subId == card.subId }
            active += card
        }

        private fun choose() {
            val sim = world.radio.active.randomOrNull(random) ?: return
            tapped = sim.subId
            runBlocking { world.sender.sims.remember(CHAT, sim.subId) }
        }

        private fun check() {
            val sends = world.sends()
            val stored = runBlocking { world.dao.chatSim(CHAT) }?.let { it.simSubId to it.simSlot }
            if (stored != chosen) assertEquals("${where()}: SIM changed by no tap", tapped, stored?.first)
            chosen = stored
            tapped?.let { subId -> sends.filter { it.id !in simOf }.forEach { simOf[it.id] = subId } }
            tapped = null
            world.radio.handOvers.drop(seenHandOvers).forEach {
                assertEquals("${where()}: SIM not chosen", simOf[it.sent.first().send], it.subId)
            }
            seenHandOvers = world.radio.handOvers.size
            checkTexts(sends)
        }

        private fun checkTexts(sends: List<SendRow>) {
            val draft = world.draftText()?.split("\n").orEmpty()
            // A send given back still names its row, until that is seen to be gone.
            val dates = sends.map { it.messageDateMs }.toSet()
            val rows = world.store.rows.values
            val messages = sends.filter { it.state != SendState.DRAFT }.distinctBy { it.operationId }
            val inSends = messages.flatMap { it.body.orEmpty().split("\n") }
            val loose =
                rows
                    .filter { it.box != MessageBox.DRAFT && it.dateMs !in dates }
                    .distinctBy { it.dateMs }
                    .flatMap { it.body.split("\n") }
            val ours = draft + inSends + loose
            val shown = runBlocking { world.sender.drafts.open(CHAT) }?.body?.split("\n").orEmpty()
            val gone =
                world.radio.handOvers
                    .flatMap { it.parts.joinToString("").split("\n") }
                    .toSet()
            kept += ours.filter { it in all }
            wasOurs += ours
            // A draft of another app that nobody has touched stays where its app put it.
            val untouched = rows.filter { it.box == MessageBox.DRAFT }.map { it.body }.toSet() - wasOurs
            val places = ours.groupingBy { it }.eachCount()
            kept.forEach {
                val count = places[it] ?: 0
                val isThere = count == 1 || (count == 0 && (it in untouched || it in box.lines))
                assertTrue("${where()}: $count places of $it", isThere)
            }
            assertTrue("${where()}: sent and a draft again", (draft + shown).none { it in gone })
        }

        private fun where() = "seed $seed:$acts"
    }

    private companion object {
        const val FAILURES = 14
    }
}
