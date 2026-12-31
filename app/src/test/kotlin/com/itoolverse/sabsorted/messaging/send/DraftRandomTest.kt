package com.itoolverse.sabsorted.messaging.send

import com.itoolverse.sabsorted.data.db.DatabaseUnavailable
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.StoreDraft
import com.itoolverse.sabsorted.data.user.DraftRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.fake.FakeRow
import com.itoolverse.sabsorted.messaging.fake.StoreCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private val SEEDS = 0 until 150
private const val ACTS = 20
private val NUMBERS = listOf(CHAT, "+910000000002", "+910000000003")

/**
 * Three chats on one phone, two of which may become one, in a random order: typing and erasing, saves that arrive late and out of order, sends,
 * undo, leaving, text from outside and the same handed in again, drafts of another app and their being written
 * anew, keys that change, ends of the process, failing writes of the database and of the notes, and SIMs taken
 * out and put back. A text is a line of its own, so that each can be followed. The screen does what is written
 * beside BoxText.
 */
class DraftRandomTest {
    @Test
    fun noTextIsLostOrComesBackAndNoSimIsSwitched() {
        SEEDS.forEach { seed -> SendWorld().use { Run(it, seed).play() } }
    }

    private class Box(
        val lines: List<String> = emptyList(),
        val seen: Long,
        val fromStore: StoreDraft? = null,
    ) {
        fun with(lines: List<String>) = Box(lines, seen, fromStore)

        fun text() = lines.joinToString("\n")
    }

    private class Save(
        val chat: String,
        val box: Box,
        val version: Long,
    )

    private class Run(
        private val world: SendWorld,
        private val seed: Int,
    ) {
        private val random = Random(seed)
        private var number = CHAT
        private val timesRekeyed = HashMap<String, Int>()

        /** The number whose key another takes on where two chats have become one. */
        private val joined = HashMap<String, String>()

        /** Every key each number has had. */
        private val keysOf = HashMap<String, MutableSet<String>>()

        /** The number each text was written, shared or left for. */
        private val numberOf = HashMap<String, String>()

        /**
         * What may show once more, as what was done with it may not have been noted while the notes failed: a
         * draft of another app that was there, and a shared text that was in a draft. Nothing of them is lost.
         */
        private val mayShowAgain = mutableSetOf<String>()
        private val keys = mutableSetOf(CHAT)
        private var box = Box(seen = 0)

        /** A box saves nothing until its open has answered. */
        private var isLoaded = false

        /** What the box held when it was last loaded or saved. */
        private var clean = ""
        private val late = mutableListOf<Save>()

        /** Each with the number it was for, which its intent names each time it arrives. */
        private val handIns = mutableListOf<Pair<String, String>>()
        private var count = 0

        private val all = mutableSetOf<String>()

        /** The files that are in a draft. */
        private val attached = mutableSetOf<String>()

        /** Texts that have been somewhere that outlives the process, and were not erased. */
        private val kept = mutableSetOf<String>()

        /** Texts that have been in our draft, in a send or in a row of ours. */
        private val wasOurs = mutableSetOf<String>()

        /** Texts whose erasing was saved. */
        private val cleared = mutableSetOf<String>()

        /** The SIM last chosen in each chat: id and slot. Only a tap may change it. */
        private val chosen = HashMap<String, Pair<Int, Int>?>()
        private var tapped: Pair<String, Int>? = null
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
                "switch" to ::switch,
                "switch" to ::switch,
                "rekey" to ::rekey,
                "join" to ::join,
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
                "again" to ::again,
                "theirs" to ::theirs,
                "theirs" to ::theirs,
                "rewrite" to ::rewrite,
                "rewrite" to ::rewrite,
                "sim" to ::changeSims,
                "choose" to ::choose,
                "die" to ::startAgain,
                "attach" to ::attach,
                "detach" to ::detach,
            )

        private val chat get() = keyOf(number)

        private fun keyOf(number: String): String {
            val of = joined[number] ?: number
            return timesRekeyed[of]?.let { "$it:$of" } ?: of
        }

        fun play() {
            world.keyRule = ::keyOf
            NUMBERS.forEach { keysOf[it] = mutableSetOf(it) }
            emptyBox()
            load()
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
            val isNotesFailing = failure in NOTES_FAILURES
            if (isNotesFailing) expose()
            val isKilled =
                try {
                    run()
                    world.isDead
                } catch (_: Killed) {
                    true
                }
            disarm()
            if (isNotesFailing) expose()
            if (isKilled) startAgain()
        }

        private fun expose() {
            val shared = handIns.map { it.second }.toSet()
            val inDrafts = runBlocking { world.dao.drafts() }.flatMap { it.body.split("\n") }
            mayShowAgain += inDrafts.filter { it in shared }
            mayShowAgain += theirDrafts().map { it.value.body }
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

                7, 8 -> {
                    world.dieAt = world.points + 1 + random.nextInt(16)
                }

                9 -> {
                    world.radio.simsUnknown = true
                }

                10 -> {
                    world.failsFilesAfter = random.nextInt(3)
                }

                11 -> {
                    world.diesAtFileWrite = 1 + random.nextInt(3)
                }

                12 -> {
                    world.failsFileReads = true
                }
            }
        }

        private fun disarm() {
            world.dieAt = Int.MAX_VALUE
            world.diesAtFileWrite = 0
            world.failsDatabaseCall = { false }
            world.failsFiles = false
            world.failsFilesAfter = null
            world.failsFileReads = false
            world.store.refused.clear()
            world.store.hasAccess = true
            world.radio.throwsAfterRecording = false
            world.radio.simsUnknown = false
        }

        private fun startAgain() {
            disarm()
            world.restart()
            late.clear()
            emptyBox()
            runBlocking { world.sender.recover() }
            // A screen that opens a chat shows its draft.
            load()
        }

        private fun emptyBox() {
            box = Box(seen = world.sender.drafts.boxRead())
            clean = ""
            isLoaded = false
        }

        private fun next(of: String = number) =
            "t${count++}".also {
                all += it
                numberOf[it] = of
            }

        private fun save(
            what: Box,
            to: String = chat,
            version: Long = world.sender.drafts.boxRead(),
            isForSend: Boolean = false,
        ): SaveResult =
            runBlocking {
                val text =
                    BoxText(
                        to,
                        listOf(to.substringAfter(':')),
                        what.text(),
                        seen = what.seen,
                        fromStore = what.fromStore,
                        isForSend = isForSend,
                    )
                world.sender.drafts.save(text, version)
            }

        private fun show(draft: ShownDraft) {
            box = Box(draft.body.split("\n").filter { it.isNotEmpty() }, draft.seen, draft.fromStore)
            clean = box.text()
        }

        /** Saves the box and takes the answer as a screen does. With [isTaking] false the person typed on. */
        private fun saveBox(
            isTaking: Boolean = random.nextBoolean(),
            isForSend: Boolean = false,
        ): SaveEnd {
            if (!isLoaded) return SaveEnd.NOT_SAVED
            val answer = save(box, isForSend = isForSend)
            val draft = answer.draft
            when {
                answer.end == SaveEnd.SAVED && draft == null -> {
                    box = Box(box.lines, answer.seen)
                    clean = box.text()
                }

                answer.end == SaveEnd.SAVED && isTaking -> {
                    show(checkNotNull(draft))
                }

                answer.end == SaveEnd.SAVED -> {
                    clean = box.text()
                }

                answer.end == SaveEnd.OUTDATED && draft != null -> {
                    show(draft)
                }

                answer.end == SaveEnd.OUTDATED -> {
                    box = Box(seen = answer.seen)
                    clean = ""
                }
            }
            return answer.end
        }

        /** The screen saves what was typed, and then shows what is stored. */
        private fun load() {
            if (isLoaded && box.text() != clean && saveBox() != SaveEnd.SAVED) return
            val mark = world.sender.drafts.boxRead()
            // A box whose draft cannot be read keeps what it shows.
            val read = runCatching { runBlocking { world.sender.drafts.open(chat) } }
            if (read.exceptionOrNull() is DatabaseUnavailable) return
            val shown = read.getOrThrow()
            isLoaded = true
            if (shown != null) {
                show(shown)
            } else {
                box = Box(seen = mark)
                clean = ""
            }
        }

        // What could not be saved is lost with the screen, as it has never been kept.
        private fun leaveScreen() {
            if (box.text() != clean) saveBox()
            emptyBox()
        }

        private fun switch() {
            leaveScreen()
            number = NUMBERS.filter { it != number }.random(random)
            keys += chat
            load()
        }

        private fun rekey() {
            leaveScreen()
            val of = NUMBERS.random(random).let { joined[it] ?: it }
            timesRekeyed[of] = (timesRekeyed[of] ?: 0) + 1
            keysChanged()
        }

        // As where two ways of writing one number turn out to be the same.
        private fun join() {
            if (joined.isNotEmpty()) return
            leaveScreen()
            joined[NUMBERS[1]] = NUMBERS[0]
            keysChanged()
        }

        private fun keysChanged() {
            NUMBERS.forEach { keysOf.getValue(it) += keyOf(it) }
            keys += NUMBERS.map(::keyOf)
            // A save of a screen for the old key that is still on its way is not played.
            late.clear()
            load()
        }

        // Not always loaded first: the screen can be behind what is stored.
        private fun type() {
            if (random.nextBoolean()) load()
            box = box.with(box.lines + next())
            if (random.nextInt(3) > 0) saveBox()
        }

        private fun erase() {
            load()
            if (!isLoaded || box.lines.isEmpty()) return
            val gone = if (random.nextBoolean()) box.lines else listOf(box.lines.random(random))
            box = box.with(box.lines - gone.toSet())
            // The person's own wish, whether or not it can be saved.
            kept -= gone.toSet()
            all -= gone.toSet()
            if (saveBox() == SaveEnd.SAVED) cleared += gone
        }

        private fun read() {
            if (isLoaded && box.text() != clean) late += Save(chat, box, world.sender.drafts.boxRead())
        }

        private fun deliver() {
            if (late.isEmpty()) return
            val one = late.removeAt(random.nextInt(late.size))
            save(one.box, one.chat, one.version)
        }

        private fun simToUse(): Int? {
            val answer = runBlocking { world.sender.simFor(chat) }
            val there =
                chosen[chat]?.let { (id, slot) -> world.radio.active.any { it.subId == id && it.slot == slot } }
            if (there == false) assertTrue("${where()}: $answer", answer !is SimAnswer.Use)
            if (world.radio.simsUnknown) assertNotEquals(where(), SimAnswer.Gone, answer)
            if (answer is SimAnswer.Use && there == true) assertEquals(where(), chosen[chat]?.first, answer.subId)
            if (answer is SimAnswer.Use) return answer.subId
            // The person picks one, or walks away.
            return world.radio.active
                .randomOrNull(random)
                ?.takeIf { random.nextBoolean() }
                ?.subId
        }

        private fun send() {
            load()
            if (!isLoaded || !saveToSend()) return
            val sim = simToUse() ?: return
            read()
            world.undoMs = if (random.nextBoolean()) UNDO_MS else 0
            tapped = chat to sim
            val tappedAt = world.sender.drafts.boxRead()
            val start =
                runBlocking {
                    world.sender.fromBox(
                        chat,
                        listOf(number),
                        sim,
                        box.seen,
                        tappedAt,
                        world.sender.leaves(),
                    )
                }
            val isGone =
                start is SendStart.Waiting || start is SendStart.HandedOver || start is SendStart.NotSent ||
                    start == SendStart.GivenBack
            // The screen empties its box at the tap, and shows a draft given back when it reads it.
            if (isGone) {
                box = Box(seen = tappedAt)
                clean = ""
            }
        }

        private fun saveToSend(): Boolean {
            if (box.lines.isEmpty()) box = box.with(listOf(next()))
            return saveBox(isTaking = false, isForSend = true) == SaveEnd.SAVED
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
            tapped = picked?.let { send.chatKey to it }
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

        private fun handIn(text: String): Boolean =
            runBlocking { world.sender.drafts.appendFromOutside(chat, listOf(number), text, "in $text") }

        private fun outside() {
            val text = next()
            handIns += number to text
            if (handIn(text)) kept += text else all -= text
        }

        // Android delivers the same hand-over once more. One that was taken is ignored.
        private fun again() {
            val text = handIns.filter { it.first == number }.randomOrNull(random)?.second ?: return
            // One that has been ours was taken: whatever became of it since, this changes nothing.
            if (text in wasOurs) {
                handIn(text)
                return
            }
            all += text
            if (handIn(text)) kept += text else all -= text
        }

        private fun theirDrafts() =
            world.store.rows.entries
                .filter { it.value.box == MessageBox.DRAFT }

        // Only while nothing of ours covers it, so that it is one the person can see.
        private fun theirs() {
            val isCovered =
                runBlocking { world.dao.drafts() }.any { it.recipients == number } ||
                    theirDrafts().any { it.value.address == number }
            // With text in the box the other app's draft would not be the one the person sees.
            if (isCovered || box.lines.isNotEmpty()) return
            val text = next()
            world.store.leaveDraft(number, text, world.now + count)
            kept += text
            load()
        }

        // The other app writes its draft anew, under us: the same row, with the same date or another.
        private fun rewrite() {
            val (id, row) = theirDrafts().randomOrNull(random) ?: return
            val text = next(row.address)
            // What it held before is that app's to drop, unless we have copied it.
            if (row.body !in wasOurs) kept -= row.body
            val date = if (random.nextBoolean()) row.dateMs else world.now + count
            world.store.rows[id] = FakeRow(row.address, text, date, null, MessageBox.DRAFT)
            kept += text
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
            tapped = chat to sim.subId
            runBlocking { world.sender.sims.remember(chat, sim.subId) }
        }

        // As attaching does it: into the draft, beside whatever it holds.
        private fun attach() {
            val name = "f${count++}"
            runBlocking {
                val old = world.dao.draft(chat)
                val files = listOfNotNull(old?.attachmentFiles, name).joinToString("\n")
                world.dao.putDraft(DraftRow(chat, old?.recipients ?: number, old?.body.orEmpty(), files, updatedAt = 0))
            }
            attached += name
        }

        private fun detach() {
            val old = runBlocking { world.dao.draft(chat) } ?: return
            val name = old.attachmentFiles?.substringBefore('\n') ?: return
            val left = old.attachmentFiles.substringAfter('\n', "").ifEmpty { null }
            runBlocking {
                world.dao.putDraft(DraftRow(chat, old.recipients, old.body, left, old.simSlot, old.updatedAt))
            }
            attached -= name
        }

        // A save of a box, a clear, a move and another app's draft neither bring back nor drop a file.
        private fun checkFiles() {
            val drafts = runBlocking { world.dao.drafts() }
            val there = drafts.flatMap { it.attachmentFiles?.split("\n").orEmpty() }
            assertEquals("${where()}: files", attached.sorted(), there.sorted())
        }

        private fun check() {
            checkFiles()
            val sends = world.sends()
            keys.forEach { key ->
                val stored = runBlocking { world.dao.chatSim(key) }?.let { it.simSubId to it.simSlot }
                if (stored != chosen[key]) {
                    assertEquals("${where()}: SIM changed by no tap", tapped, stored?.let { key to it.first })
                }
                chosen[key] = stored
            }
            tapped?.let { (_, subId) -> sends.filter { it.id !in simOf }.forEach { simOf[it.id] = subId } }
            tapped = null
            world.radio.handOvers.drop(seenHandOvers).forEach {
                assertEquals("${where()}: SIM not chosen", simOf[it.sent.first().send], it.subId)
            }
            seenHandOvers = world.radio.handOvers.size
            checkTexts(sends)
        }

        private fun checkTexts(sends: List<SendRow>) {
            // Not at every step: opening a chat also moves a draft to it.
            val shown =
                if (random.nextInt(3) == 0) {
                    runBlocking { world.sender.drafts.open(chat) }?.body?.split("\n").orEmpty()
                } else {
                    emptyList()
                }
            val draft = runBlocking { world.dao.drafts() }.flatMap { it.body.split("\n") }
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
            checkChats(sends)
            val ours = draft + inSends + loose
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
                val isOnce = count == 1 || (count == 0 && (it in untouched || it in box.lines))
                val isThere = isOnce || (it in mayShowAgain && (count > 0 || it in box.lines))
                assertTrue("${where()}: $count places of $it", isThere)
            }
            val returned = (draft + shown).filterNot { it in mayShowAgain }
            assertTrue("${where()}: sent and a draft again", returned.none { it in gone })
            val back = returned.filter { it in cleared }
            assertTrue("${where()}: cleared and back: $back", back.isEmpty())
        }

        // A text is only ever in a chat that its number has, or has had.
        private fun checkChats(sends: List<SendRow>) {
            val held =
                runBlocking { world.dao.drafts() }.map { it.chatKey to it.body } +
                    sends.map { it.chatKey to it.body.orEmpty() }
            held.forEach { (key, body) ->
                body.split("\n").filter { it in numberOf }.forEach {
                    val of = numberOf.getValue(it)
                    val had = keysOf.getValue(of) + joinedKeys(of)
                    assertTrue("${where()}: $it of $of in the chat $key", key in had)
                }
            }
        }

        // Chats that became one hold each other's texts from then on, also under keys each had.
        private fun joinedKeys(number: String): Set<String> {
            val of = joined[number] ?: number
            val group = NUMBERS.filter { (joined[it] ?: it) == of }
            return if (group.size == 1) emptySet() else group.flatMap { keysOf.getValue(it) }.toSet()
        }

        private fun where() = "seed $seed:$acts"
    }

    private companion object {
        const val FAILURES = 20
        val NOTES_FAILURES = setOf(5, 10, 11, 12)
    }
}
