package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.ChatDecisionRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RestoreNoteFaultsTest {
    @get:Rule
    internal val world = RestoreWorld()

    private val mine = storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000)
    private val prints = printsOf(mine, OwnNumbers())

    private fun orphan(
        star: Long?,
        country: String? = null,
    ) = BackupRecord.MessageNote(
        kind = "sms",
        fingerprint = prints.fingerprint,
        exactPrint = prints.exact,
        date = mine.dateMs,
        starredAt = star,
        decidedAt = star,
        country = country,
    )

    @Test
    fun unpinnedStaysUnpinned() =
        world.run {
            sync.user.dao().upsertChatDecision(ChatDecisionRow("made-up-chat", null, null, 0))
            file(sms(1), BackupRecord.ChatNote("made-up-chat", TIME, TIME))
            restore()
            val row =
                sync.user
                    .dao()
                    .allChatDecisions()
                    .single()
            assertEquals(null to null, row.pinnedAt to row.mutedAt)
        }

    @Test
    fun aCountryOnlyNoteDoesNotDropAWaitingStar() =
        world.run {
            sync.arrive(mine)
            sync.addNote(mine) { it.copy(country = "IN", decidedAt = null) }
            file(sms(2), orphan(TIME))
            restore()
            assertEquals(TIME, noteOf(mine.ref)?.starredAt)
        }

    @Test
    fun aWaitingCountryIsNoDecision() =
        world.run {
            file(sms(2), orphan(null, "IN"))
            restore()
            assertNull(sync.allNotes().single { it.exactPrint == prints.exact }.decidedAt)
        }

    @Test
    fun aStaleNoteAtTheIdGetsNothing() =
        world.run {
            sync.arrive(mine)
            sync.addNote(mine) {
                it.copy(exactPrint = "made-up-other", fingerprint = "made-up-other", country = "IN", decidedAt = null)
            }
            file(sms(1), BackupRecord.MessageNote(n = 1, starredAt = TIME, binAt = TIME))
            restore()
            val stale = sync.allNotes().single { it.exactPrint == "made-up-other" }
            assertEquals(null to null, stale.starredAt to stale.binAt)
            assertEquals(TIME, sync.allNotes().single { it.exactPrint == prints.exact }.starredAt)
        }

    @Test
    fun aStoreSilentAfterTheInsertDoesNotDropDecisions() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, starredAt = TIME))
            adding.after = { if (it == "insertSms") sync.store.failNext = 1 }
            restore()
            val starred = sync.allNotes().count { it.starredAt != null }
            assertTrue("state ${state()} starred $starred", starred == 1 || state()?.name != "DONE")
        }

    @Test
    fun endedAfterAgreeingToSettingsSuspendsRemoval() =
        world.run {
            file(sms(1))
            assertTrue(engine.begin(look(), withSettings = true))
            engine.stop()
            assertTrue(
                sync.phoneState.state
                    .first()
                    .isPurgeSuspended,
            )
        }

    @Test
    fun anOwnBinEntryForABroughtBackMessageStartsAnew() =
        world.run {
            val back = storedSms(10_001, body = "Made-up message 1", dateMs = TIME + 1_000)
            sync.arrive(back)
            sync.addNote(back) { it.copy(binAt = 7, decidedAt = 7, identicalCount = 1) }
            sync.store.remove(back.ref)
            file(sms(1))
            restore()
            assertEquals(sync.phone.now, noteOf(MessageRef(MessageKind.SMS, 10_001))?.binAt)
        }

    private val twin = storedSms(2, body = "Made-up message 1", dateMs = TIME + 1_000)

    private fun orphanBin() =
        BackupRecord.MessageNote(
            kind = "sms",
            fingerprint = prints.fingerprint,
            exactPrint = prints.exact,
            date = mine.dateMs,
            identicalCount = 1,
            binAt = TIME,
            decidedAt = TIME,
        )

    private suspend fun RestoreWorld.takeOut() {
        val note = sync.allNotes().single { it.binAt != null }
        sync.user.dao().updateNote(note.copy(binAt = null, keptAt = TIME + 5))
    }

    @Test
    fun aTwinIsNotBinnedByTheSecondRunAfterThePersonTookTheFirstOut() =
        world.run {
            sync.arrive(mine, twin)
            file(sms(2), orphanBin())
            restore()
            takeOut()
            restore()
            assertEquals(0, sync.allNotes().count { it.binAt != null })
        }

    @Test
    fun aSecondRunDoesNotWaitWithTheOldBin() =
        world.run {
            sync.arrive(mine)
            file(sms(2), orphanBin())
            restore()
            takeOut()
            restore()
            assertEquals(0, sync.allNotes().count { it.binAt != null })
        }

    @Test
    fun thePhonesWaitingNoteComesBeforeTheFiles() =
        world.run {
            sync.user.dao().insertNote(
                MessageDecisionRow(
                    kind = mine.ref.kind,
                    providerId = null,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    recipe = 1,
                    dateMs = mine.dateMs,
                    keptAt = 5,
                    decidedAt = 5,
                    unmatchedSince = 5,
                    changeSeq = 0,
                ),
            )
            file(sms(2), orphanBin())
            restore()
            // The message comes back, as from an older backup.
            file(sms(1))
            restore()
            assertNull(sync.allNotes().singleOrNull { it.providerId != null && it.binAt != null })
        }

    // The file binned one of two; the phone's own waiting bin note took that one's place in the first run.
    @Test
    fun theOtherTwinIsNotBinnedOnceThePersonTookOneOut() =
        world.run {
            sync.user.dao().insertNote(
                MessageDecisionRow(
                    kind = mine.ref.kind,
                    providerId = null,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    recipe = 1,
                    dateMs = mine.dateMs,
                    binAt = 5,
                    identicalCount = 1,
                    decidedAt = 5,
                    unmatchedSince = 5,
                    changeSeq = 0,
                ),
            )
            file(
                sms(1),
                sms(2, body = "Made-up message 1", date = mine.dateMs),
                BackupRecord.MessageNote(n = 2, binAt = TIME),
            )
            restore()
            takeOut()
            restore()
            assertEquals(0, sync.allNotes().count { it.binAt != null })
        }

    // Two of the same words in the file, the note of one with its message and the note of the other waiting.
    @Test
    fun aWaitingAndAPairedDecisionOfEqualMessagesBothComeAcross() =
        world.run {
            fun named(isBin: Boolean) =
                BackupRecord.MessageNote(
                    n = 1,
                    starredAt = TIME.takeIf { !isBin },
                    binAt = TIME.takeIf { isBin },
                    decidedAt = TIME,
                )

            fun waiting(isBin: Boolean) =
                BackupRecord.MessageNote(
                    kind = "sms",
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    date = mine.dateMs,
                    identicalCount = 1,
                    starredAt = TIME.takeIf { !isBin },
                    binAt = TIME.takeIf { isBin },
                    decidedAt = TIME,
                )

            val both = listOf(false, true)
            val cases = both.flatMap { a -> both.flatMap { b -> both.map { c -> Triple(a, b, c) } } }
            cases.forEach { (isNamedBin, isWaitingBin, isWaitingFirst) ->
                val told = "bins $isNamedBin $isWaitingBin, waiting first $isWaitingFirst"
                sync.reset()
                sync.store.clear()
                adding = FakeAddingStore(sync.store) { sync.phone.ready }
                restart()
                val notes = listOf(named(isNamedBin), waiting(isWaitingBin))
                val inOrder = if (isWaitingFirst) notes.reversed() else notes
                file(*(listOf(sms(1, body = "Made-up message 1", date = mine.dateMs)) + inOrder).toTypedArray())
                val bins = listOf(isNamedBin, isWaitingBin).count { it }

                repeat(2) { run ->
                    restore()
                    val held = sync.allNotes()
                    assertEquals(
                        "$told, run $run",
                        listOf(2, bins, 2 - bins),
                        listOf(held.size, held.count { it.binAt != null }, held.count { it.starredAt != null }),
                    )
                }
            }
        }
}
