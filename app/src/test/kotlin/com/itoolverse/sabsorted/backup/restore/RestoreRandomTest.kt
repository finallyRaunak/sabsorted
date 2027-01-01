// Random phones and two files, ended at random places, with messages arriving, deleted and given an id anew in
// between. Some are refused by the store, and notes of other messages lie at ids. The second class adds pictures,
// messages that were not sent, rules, and a store that is wrong about a write. Each prints its seed and how often
// each thing happened.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val ROUNDS = 15
private const val UNSENT = 1
private val PICTURES = setOf(4, 5)
private val PHOTO = byteArrayOf(5, 6, 7, 8)
private const val KINDS = 6
private const val MOST = 4
private const val ENDS = 6
private const val BAD = "Made-up refused"

/** One round: what was put on the phone and in the files, and what the person did. */
private class Round(
    val world: RestoreWorld,
    val random: Random,
    val isRich: Boolean,
    val seen: MutableMap<String, Int>,
) {
    private var nextId = 1L
    private var arrivals = 0
    val ids = mutableListOf<Long>()
    val arrived = mutableListOf<String>()

    /** Deleted by the person while a run was going, by text. */
    val deletedInRun = HashMap<String, Int>()
    val fileBins = HashMap<String, Int>()
    val phoneBins = HashMap<String, Int>()
    val inFiles = HashMap<String, Int>()

    fun body(kind: Int) = if (kind == 0) BAD else "Made-up message $kind"

    private fun isPicture(body: String) = isRich && PICTURES.any { body(it) == body }

    private fun isUnsent(body: String) = isRich && body == body(UNSENT)

    fun saw(
        event: String,
        times: Int = 1,
    ) {
        if (times > 0) seen.merge(event, times, Int::plus)
    }

    private fun message(
        id: Long,
        body: String,
        date: Long,
    ): StoredMessage =
        if (isPicture(body)) {
            val parts = listOf(textPart(0, body), filePart(1, shaOf(PHOTO), byteLength = PHOTO.size.toLong()))
            storedMms(id, dateMs = date, parts = parts)
        } else {
            val box = if (isUnsent(body)) MessageBox.FAILED else MessageBox.INBOX
            storedSms(id, body = body, dateMs = date, box = box)
        }

    fun addToPhone(
        body: String,
        id: Long = nextId++,
        date: Long = if (body.startsWith("Made-up arrival")) TIME + arrived.size * 1_000L else TIME,
    ): StoredMessage {
        val message = message(id, body, date)
        world.sync.store.add(message)
        ids += id
        return message
    }

    // The person's own choices, and notes of messages that had an id before.
    suspend fun fillPhone() {
        repeat(KINDS) { kind ->
            repeat(random.nextInt(MOST)) {
                if (random.nextInt(MOST) != 0) {
                    addToPhone(body(kind))
                } else {
                    addChosen(body(kind))
                }
            }
        }
        repeat(random.nextInt(MOST)) {
            val gone = storedSms(9_000L + it, body = "Made-up stale $it", dateMs = TIME)
            val at = ids.randomOrNull(random) ?: return@repeat
            if (world.noteOf(MessageRef(gone.ref.kind, at)) != null) return@repeat
            val decidedAt = 1L.takeIf { random.nextBoolean() }
            world.sync.addNote(gone, at) { note -> note.copy(country = "IN", decidedAt = decidedAt) }
        }
    }

    // Arrived, so that it has its row, and with choices of the person.
    private suspend fun addChosen(body: String) {
        val message = message(nextId++, body, TIME)
        ids += message.ref.id
        world.sync.arrive(message)
        val isBinned = random.nextBoolean()
        world.sync.addNote(message) { it.copy(starredAt = 5, binAt = 5L.takeIf { isBinned }, identicalCount = 1) }
        if (isBinned) phoneBins.merge(body, 1, Int::plus)
    }

    /** A file, and how often each text is in it. */
    fun newFile(): Map<String, Int> {
        val counts = (0 until KINDS).associate { body(it) to random.nextInt(MOST) }
        val bodies = counts.flatMap { (text, count) -> List(count) { text } }.shuffled(random)
        val records =
            bodies.mapIndexed { at, text ->
                val n = at + 1
                when {
                    isPicture(text) -> {
                        mms(n, listOf(text(0, text), picturePart(1, PHOTO)), date = TIME)
                    }

                    isUnsent(text) -> {
                        sms(n, text, date = TIME, box = FileBox.FAILED, sendState = FileSendState.FAILED)
                    }

                    else -> {
                        sms(n, text, date = TIME)
                    }
                }
            }
        val chunks = records.filterIsInstance<BackupRecord.Mms>().map { chunk(it.n, 1, PHOTO) }
        val notes =
            records.indices.filter { random.nextInt(MOST) == 0 }.map {
                val isBinned = random.nextBoolean()
                if (isBinned) fileBins.merge(bodies[it], 1, Int::plus)
                BackupRecord.MessageNote(n = it + 1, starredAt = TIME, binAt = TIME.takeIf { isBinned })
            }
        val inTurn =
            records.flatMap { record ->
                listOf<BackupRecord>(record) +
                    chunks.filter { it.n == (record as? BackupRecord.Mms)?.n }
            }
        world.file(*(inTurn + rules() + notes).toTypedArray())
        saw("pictures in a file", chunks.size)
        counts.forEach { (text, count) -> inFiles.merge(text, count, ::maxOf) }
        return counts
    }

    private suspend fun delete(): StoredMessage? {
        val all = world.messages().filter { it.box != MessageBox.DRAFT && it.ref.kind == MessageKind.SMS }
        val gone = all.randomOrNull(random) ?: return null
        world.sync.store.remove(gone.ref)
        return gone
    }

    // Rules of all kinds, for senders and words that some of the messages have and others do not.
    private fun rules(): List<BackupRecord> {
        if (!isRich) return emptyList()
        val rules =
            listOf(
                BackupRecord.SpamNote(SpamRuleType.WORDS.name, "message 2", TIME),
                BackupRecord.SpamNote(SpamRuleType.SENDER.name, "made-up-sender", TIME),
                BackupRecord.SenderNote("made-up-blocked", SenderList.BLOCKED.name, TIME),
                BackupRecord.SenderNote(phoneSender(1), SenderList.MUTED.name, TIME),
            ).filter { random.nextBoolean() }
        saw("rules in a file", rules.size)
        return rules
    }

    // Messages arrive, one is deleted, and an id is used again.
    suspend fun between() {
        val arrival = "Made-up arrival ${arrivals++}"
        arrived += arrival
        saw("arrivals between runs")
        when (random.nextInt(MOST)) {
            0 -> addToPhone(arrival)
            1 -> delete().also { addToPhone(arrival) }
            else -> addToPhone(arrival, delete()?.also { saw("ids used again between runs") }?.ref?.id ?: nextId++)
        }
    }

    /** At an insert of the run: one of the phone is deleted and its id given to a new message. */
    fun duringRun() {
        var isDone = false
        world.adding.after = { name ->
            if (name == "insertSms" && !isDone && random.nextInt(MOST) == 0) {
                isDone = true
                kotlinx.coroutines.runBlocking {
                    val gone = delete() ?: return@runBlocking
                    deletedInRun.merge(keyOf(gone), 1, Int::plus)
                    saw("ids used again during a run")
                    val arrival = "Made-up arrival ${arrivals++}"
                    arrived += arrival
                    addToPhone(arrival, gone.ref.id)
                }
            }
        }
    }
}

private fun keyOf(message: StoredMessage) =
    message.body.ifEmpty { message.parts.firstNotNullOfOrNull { it.text }.orEmpty() }

internal class RandomRestores(
    private val world: RestoreWorld,
    private val isRich: Boolean,
) {
    private val seen = sortedMapOf<String, Int>()

    suspend fun run(rounds: Int) =
        with(world) {
            val seed = System.nanoTime()
            println("restore seed $seed")
            val random = Random(seed)
            repeat(rounds) { number ->
                sync.reset()
                sync.store.clear()
                adding = FakeAddingStore(sync.store) { sync.phone.ready }
                restart()
                val round = Round(this, random, isRich, seen)
                round.fillPhone()
                repeat(2) { file -> restoreOnce(round, "seed $seed, round $number, file $file") }
            }
            println("restore seen $seen")
        }

    private suspend fun RestoreWorld.restoreOnce(
        round: Round,
        told: String,
    ) {
        val inFile = round.newFile()
        val before = messages().groupingBy(::keyOf).eachCount()
        val own = decided()
        round.deletedInRun.clear()
        adding.badWord = BAD
        check(engine.begin(look(), withSettings = false))
        endAtRandom(round)
        adding.badWord = BAD
        engine.goOn()
        adding.after = {}

        assertEquals(told, OperationState.DONE, state())
        // As after any change of the store: a note of a message deleted meanwhile lets its id go.
        sync.pass.run()
        checkMessages(round, inFile, before, told)
        checkChoices(round, own, told)
        checkSends(round, told)
        // What was deleted while the run went comes back with the next, and then nothing changes.
        if (round.deletedInRun.isNotEmpty()) restore()
        val content = phoneContent()
        val notes = noteLines()
        restore()
        assertEquals("$told, second run", content, phoneContent())
        assertEquals("$told, second run", notes, noteLines())
    }

    // Each end is at a step of the store or of a database.
    private suspend fun RestoreWorld.endAtRandom(round: Round) {
        repeat(round.random.nextInt(ENDS)) {
            if (state() == OperationState.DONE) return
            adding.badWord = BAD
            round.duringRun()
            if (isRich && round.random.nextBoolean()) adding.loseNext = 1
            if (round.random.nextBoolean()) {
                adding.dieAt = adding.steps + 1 + round.random.nextInt(KINDS * 2)
                round.saw("ends set at a step of the store")
            } else {
                round.saw("ends set at a step of a database")
                sync.driver.dieAt = sync.driver.steps + 1 + round.random.nextInt(KINDS * MOST * MOST)
            }
            val isLosing = adding.loseNext > 0
            if (runCatching { engine.goOn() }.isFailure || state() != OperationState.DONE) round.saw("runs ended early")
            if (isLosing && adding.loseNext == 0) round.saw("answers lost")
            adding.loseNext = 0
            adding.dieAt = Int.MAX_VALUE
            adding.after = {}
            restart()
            if (state() != OperationState.DONE) round.between()
        }
    }

    // A record names the message it was made for, and no message has two.
    private suspend fun RestoreWorld.checkSends(
        round: Round,
        told: String,
    ) {
        messages().filter { it.ref.kind == MessageKind.SMS }.forEach { message ->
            val named = sync.user.sends().sendsNaming(MessageKind.SMS, message.ref.id, sync.exactOf(message))
            val own = named.count { it.exactPrint == sync.exactOf(message) }
            assertTrue("$told, ${keyOf(message)} has $own records", own <= 1)
            round.saw("send records there", own)
        }
    }

    // No message of the phone is lost or changed, and none of the file is missing unless the store refused it.
    private suspend fun RestoreWorld.checkMessages(
        round: Round,
        inFile: Map<String, Int>,
        before: Map<String, Int>,
        told: String,
    ) {
        val found = messages().groupingBy(::keyOf).eachCount()
        assertEquals(told, 0, messages().count { it.box == MessageBox.DRAFT })
        inFile.forEach { (body, count) ->
            if (body != BAD) {
                val least = count - (round.deletedInRun[body] ?: 0)
                assertTrue("$told, $body $found of $count", (found[body] ?: 0) >= least)
            }
        }
        found.forEach { (body, count) ->
            val most = maxOf(before[body] ?: 0, round.inFiles[body] ?: 0, if (body in round.arrived) 1 else 0)
            assertTrue("$told, $body doubled", count <= most)
        }
        assertTrue(told, (found[BAD] ?: 0) <= (before[BAD] ?: 0))
        val refused = maxOf(0, (inFile[BAD] ?: 0) - (found[BAD] ?: 0))
        // One deleted by the person after it was paired is not counted as refused.
        val least = refused - (round.deletedInRun[BAD] ?: 0)
        val skipped = lastState().skipped
        round.saw("refused", skipped)
        round.saw("added", lastState().added)
        round.saw("senders blocked", lastState().blockedSenders)
        assertTrue("$told, refused $skipped, not $least to $refused", skipped in least..refused)
    }

    // Nothing is hidden that neither side hid, and no choice of the phone is changed.
    private suspend fun RestoreWorld.checkChoices(
        round: Round,
        own: Map<Long, MessageDecisionRow>,
        told: String,
    ) {
        val hidden = HashMap<String, Int>()
        messages().forEach { if (noteOf(it.ref)?.binAt != null) hidden.merge(keyOf(it), 1, Int::plus) }
        hidden.forEach { (body, count) ->
            val most = (round.fileBins[body] ?: 0) + (round.phoneBins[body] ?: 0)
            assertTrue("$told, $body hidden $count of $most", count <= most)
        }
        val now = sync.allNotes().associateBy { it.id }
        own.forEach { (id, was) ->
            val row = checkNotNull(now[id]) { "$told, a note is gone" }
            assertEquals("$told, note $id", choicesOf(was), choicesOf(row))
        }
    }

    private suspend fun RestoreWorld.decided() = sync.allNotes().filter { it.decidedAt != null }.associateBy { it.id }

    // A bin entry of a message that was brought back starts anew, so its time is not compared.
    private fun choicesOf(row: MessageDecisionRow) =
        listOf(row.exactPrint, row.starredAt, row.binAt != null, row.archivedAt, row.decidedAt)

    private suspend fun RestoreWorld.noteLines() = sync.allNotes().map { "${it.providerId} ${choicesOf(it)}" }.sorted()
}

class RestoreRandomTest {
    @get:Rule
    internal val world = RestoreWorld()

    @Test
    fun theLawsHoldWhateverHappensBetween() = world.run { RandomRestores(world, isRich = false).run(ROUNDS) }
}
