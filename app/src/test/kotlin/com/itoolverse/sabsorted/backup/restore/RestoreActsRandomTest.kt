// The same file run again and again, with the person acting on messages in between: taking out of the bin,
// starring, unstarring, archiving and unarchiving, among twins and single messages, with notes waiting on both
// sides. The seed is printed and how often each thing was done.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val ROUNDS = 20
private const val RUNS = 3
private const val KINDS = 3
private const val MOST = 3

class RestoreActsRandomTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val seen = sortedMapOf<String, Int>()

    private fun saw(event: String) {
        seen.merge(event, 1, Int::plus)
    }

    private fun message(
        kind: Int,
        id: Long = 1,
    ) = storedSms(id, body = "Made-up message $kind", dateMs = TIME)

    private fun printOf(message: StoredMessage) = printsOf(message, OwnNumbers())

    // Found by chance. The phone's own waiting bins took the place of the file's, and one was taken out again.
    @Test
    fun aTwinTakenOutOfTheBinIsNotMadeUpForByAWaitingOne() =
        world.run {
            val prints = printOf(message(0))
            repeat(2) { sync.user.dao().insertNote(waiting(prints.fingerprint, prints.exact, isBinned = true)) }
            val orphan =
                BackupRecord.MessageNote(
                    kind = MessageKind.SMS.name,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    date = TIME,
                    identicalCount = 1,
                    binAt = TIME,
                    decidedAt = TIME,
                )
            val stars = List(2) { BackupRecord.MessageNote(n = it + 1, starredAt = TIME) }
            val twins = List(2) { sms(it + 1, message(0).body, date = TIME) }
            file(*(twins + stars + orphan + orphan).toTypedArray())
            restore()
            val binned = sync.allNotes().first { it.binAt != null && it.providerId != null }
            sync.user.dao().updateNote(
                binned.copy(binAt = null, keptAt = sync.phone.now, decidedAt = sync.phone.now),
            )
            val before = sync.allNotes()

            restore()

            check(before, "by hand")
        }

    @Test
    fun noRunHidesWhatThePersonShowedOrReplacesADecision() =
        world.run {
            val seed = System.nanoTime()
            println("restore acts seed $seed")
            val random = Random(seed)
            repeat(ROUNDS) { number ->
                sync.reset()
                sync.store.clear()
                adding = FakeAddingStore(sync.store) { sync.phone.ready }
                restart()
                fill(random)
                restore()
                repeat(RUNS) { turn ->
                    act(random)
                    val before = sync.allNotes()
                    restore()
                    check(before, "seed $seed, round $number, run $turn")
                }
            }
            println("restore acts seen $seen")
        }

    // Found by chance too: both twins are on the phone, and the file bins one of its own two.
    @Test
    fun theOtherTwinIsNotBinnedForOneTakenOut() =
        world.run {
            repeat(2) { sync.arrive(message(0, it + 1L)) }
            val first = messages().first()
            sync.addNote(first) { it.copy(binAt = sync.phone.now, decidedAt = sync.phone.now) }
            file(
                sms(1, message(0).body, date = TIME),
                sms(2, message(0).body, date = TIME),
                BackupRecord.MessageNote(n = 1, starredAt = TIME),
                BackupRecord.MessageNote(n = 2, binAt = TIME),
            )
            restore()
            val binned = sync.allNotes().single { it.binAt != null }
            sync.user.dao().updateNote(
                binned.copy(binAt = null, keptAt = sync.phone.now, decidedAt = sync.phone.now),
            )
            val before = sync.allNotes()

            restore()

            check(before, "by hand")
        }

    // Messages on the phone, some twice; a file with notes of messages it holds and of ones it does not; and
    // notes of the phone that wait.
    private suspend fun RestoreWorld.fill(random: Random) {
        var id = 1L
        repeat(KINDS) { kind -> repeat(random.nextInt(MOST)) { sync.arrive(message(kind, id++)) } }
        val bodies = (0 until KINDS).flatMap { kind -> List(random.nextInt(MOST)) { kind } }.shuffled(random)
        val records = bodies.mapIndexed { at, kind -> sms(at + 1, message(kind).body, date = TIME) }
        val named =
            records.indices.filter { random.nextBoolean() }.map {
                saw("notes of messages in the file")
                BackupRecord.MessageNote(
                    n = it + 1,
                    starredAt = TIME.takeIf { random.nextBoolean() },
                    binAt = TIME.takeIf { random.nextBoolean() },
                    archivedAt = TIME.takeIf { random.nextBoolean() },
                )
            }
        val orphans =
            List(random.nextInt(MOST * 2)) {
                saw("waiting notes in the file")
                val prints = printOf(message(random.nextInt(KINDS)))
                val isBinned = random.nextBoolean()
                BackupRecord.MessageNote(
                    kind = MessageKind.SMS.name,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    date = TIME,
                    identicalCount = 1,
                    binAt = TIME.takeIf { isBinned },
                    archivedAt = TIME.takeIf { !isBinned },
                    decidedAt = TIME,
                )
            }
        file(*(records + named + orphans).toTypedArray())
        repeat(random.nextInt(MOST)) {
            saw("waiting notes of the phone")
            val prints = printOf(message(random.nextInt(KINDS)))
            val isBinned = random.nextBoolean()
            sync.user.dao().insertNote(waiting(prints.fingerprint, prints.exact, isBinned))
        }
    }

    private fun waiting(
        fingerprint: String,
        exactPrint: String,
        isBinned: Boolean,
    ) = MessageDecisionRow(
        kind = MessageKind.SMS,
        providerId = null,
        fingerprint = fingerprint,
        exactPrint = exactPrint,
        recipe = 1,
        dateMs = TIME,
        binAt = 5L.takeIf { isBinned },
        keptAt = 5L.takeIf { !isBinned },
        identicalCount = 1,
        decidedAt = 5,
        unmatchedSince = 5,
        changeSeq = 0,
    )

    private suspend fun RestoreWorld.act(random: Random) {
        messages().forEach { message ->
            if (random.nextInt(MOST) != 0) return@forEach
            val note = noteOf(message.ref)
            if (note == null) {
                saw("stars on a message without a note")
                sync.addNote(message) { it.copy(starredAt = sync.phone.now) }
            } else {
                sync.user.dao().updateNote(changed(note, random))
            }
        }
    }

    private fun RestoreWorld.changed(
        note: MessageDecisionRow,
        random: Random,
    ): MessageDecisionRow {
        val now = sync.phone.now
        val decided = note.copy(decidedAt = now)
        return when {
            note.binAt != null -> {
                saw("taken out of the bin")
                decided.copy(binAt = null, keptAt = now)
            }

            random.nextBoolean() -> {
                saw(if (note.starredAt == null) "stars" else "unstars")
                decided.copy(starredAt = now.takeIf { note.starredAt == null })
            }

            else -> {
                saw(if (note.archivedAt == null) "archives" else "unarchives")
                decided.copy(archivedAt = now.takeIf { note.archivedAt == null })
            }
        }
    }

    private fun choicesOf(row: MessageDecisionRow) =
        listOf(row.exactPrint, row.starredAt, row.binAt != null, row.archivedAt, row.keptAt, row.decidedAt)

    private suspend fun RestoreWorld.check(
        before: List<MessageDecisionRow>,
        told: String,
    ) {
        val after = sync.allNotes()
        val byId = after.associateBy { it.id }
        before.filter { it.decidedAt != null }.forEach {
            assertEquals("$told, note ${it.id}", choicesOf(it), byId[it.id]?.let(::choicesOf))
        }

        // Waiting or not: no note that hides is more than there was.
        fun hidden(notes: List<MessageDecisionRow>) =
            notes.filter { it.binAt != null || it.archivedAt != null }.groupingBy { it.exactPrint }.eachCount()
        val was = hidden(before)
        hidden(after).forEach { (print, count) ->
            assertTrue("$told, $count hidden where ${was[print]} were", count <= (was[print] ?: 0))
        }
    }
}
