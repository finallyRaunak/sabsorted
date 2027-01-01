// One test for each check of a restore that the ordinary made-up phone does not run into.

package com.itoolverse.sabsorted.backup.restore

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val WITH_LIMIT = BackupRecord.Settings(mapOf("bin_limit" to BinLimit.DAYS_30.name))
private val BLOCK = BackupRecord.SenderNote(phoneSender(5), SenderList.BLOCKED.name, TIME)

class RestoreGuardsTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.execute(sql: String) {
        sync.user.useWriterConnection { connection -> connection.usePrepared(sql) { it.step() } }
    }

    private suspend fun RestoreWorld.isSuspended() =
        sync.phoneState.state
            .first()
            .isPurgeSuspended

    @Test
    fun aNoteMadeWhileOtherNumbersWereOursIsStillOfItsMessage() =
        world.run {
            val own = phoneSender(9)
            sync.phoneState.update { it.copy(earlierOwnNumbers = setOf(setOf(own))) }
            val parties =
                listOf(
                    Party(PartyRole.FROM, phoneSender(1)),
                    Party(PartyRole.TO, own),
                    Party(PartyRole.TO, phoneSender(2)),
                )
            val picture = storedMms(1, parties = parties, dateMs = TIME, parts = listOf(textPart(0, "Made-up words")))
            sync.arrive(picture)
            val then = printsOf(picture, OwnNumbers(listOf(own)))
            sync.addNote(picture) { it.copy(exactPrint = then.exact, fingerprint = then.fingerprint, decidedAt = null) }
            val record = mms(1, listOf(text(0, "Made-up words")), date = TIME)
            file(record.to(parties), BackupRecord.MessageNote(n = 1, starredAt = TIME))

            restore()

            val note = sync.allNotes().single()
            assertEquals(picture.ref.id to TIME, note.providerId to note.starredAt)
        }

    private fun BackupRecord.Mms.to(parties: List<Party>) =
        BackupRecord.Mms(
            n,
            parties.map {
                com.itoolverse.sabsorted.backup.file
                    .FileParty(it.role.name.lowercase(), it.address)
            },
            date,
            null,
            box,
            read,
            null,
            this.parts,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
        )

    @Test
    fun anArchivedMessageIsHeldAgainstAWordRuleToo() =
        world.run {
            val kept = storedSms(1, body = "Made-up lottery words", dateMs = TIME)
            sync.arrive(kept)
            sync.addNote(kept) { it.copy(archivedAt = TIME) }
            sync.catchUp.run()
            assertEquals(MessagePlace.ARCHIVE, sync.rowOf(kept.ref).placement)
            file(sms(2), BackupRecord.SpamNote(SpamRuleType.WORDS.name, "lottery", TIME))

            restore()
            sync.rebuild.run()

            assertEquals(MessagePlace.ARCHIVE, sync.rowOf(kept.ref).placement)
        }

    @Test
    fun aWordRuleThePersonMakesWhileTheRulesAreMergedIsStillTried() =
        world.run {
            val shown = storedSms(1, body = "Made-up lottery words", dateMs = TIME)
            sync.arrive(shown)
            file(sms(2), BLOCK)
            var isMade = false
            afterRebuild = {
                if (!isMade) {
                    isMade = true
                    val info = checkNotNull(sync.user.dao().info())
                    val number = info.lastChange + 1
                    sync.user.dao().putInfo(info.copy(lastChange = number))
                    sync.user.dao().upsertSpamRule(
                        SpamRuleRow(0, SpamRuleType.WORDS, "lottery", TIME, null, number),
                    )
                }
            }

            restore()
            sync.rebuild.run()

            assertEquals(MessagePlace.SPAM, sync.rowOf(shown.ref).placement)
        }

    @Test
    fun rulesAreNotWrittenIntoAnotherUserDatabaseThanTheNumberWasTakenFrom() =
        world.run {
            file(sms(1), BLOCK)
            execute(
                "CREATE TRIGGER made_up AFTER INSERT ON db_info " +
                    "BEGIN UPDATE db_info SET generation_id = generation_id || '-other'; END",
            )

            restore()

            assertEquals("PAUSED" to "DATA_UNAVAILABLE", state().toString() to problem())
            assertTrue(
                sync.user
                    .dao()
                    .senderRules()
                    .isEmpty(),
            )
        }

    @Test
    fun removalIsNotLiftedByARunThatCouldNotBeMarkedDone() =
        world.run {
            file(sms(1), WITH_LIMIT)
            execute(
                "CREATE TRIGGER made_up BEFORE UPDATE OF state ON operation WHEN NEW.state = 'DONE' " +
                    "BEGIN SELECT RAISE(IGNORE); END",
            )

            restore(withSettings = true)

            assertTrue(isSuspended())
        }

    @Test
    fun removalIsNotLiftedWhereTheSettingsWereNotSaved() =
        world.run {
            file(sms(1), WITH_LIMIT)
            settings.isSaved = false

            restore(withSettings = true)

            assertEquals("DONE" to true, state().toString() to isSuspended())
        }

    @Test
    fun nothingIsAddedWhereTheLightPassDidNotEndWell() =
        world.run {
            file(sms(1))
            lightPassEnd = PassEnd.FAILED

            restore()

            assertEquals("PAUSED" to "DATA_UNAVAILABLE", state().toString() to problem())
            assertTrue(messages().isEmpty())
        }

    @Test
    fun noMoreWaitingNotesHideThanTheFileHid() =
        world.run {
            val gone = storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000)
            val prints = printsOf(gone, OwnNumbers())

            fun orphan(
                binAt: Long?,
                starredAt: Long?,
            ) = BackupRecord.MessageNote(
                kind = "sms",
                fingerprint = prints.fingerprint,
                exactPrint = prints.exact,
                date = gone.dateMs,
                identicalCount = 1,
                binAt = binAt,
                starredAt = starredAt,
                decidedAt = TIME,
            )
            sync.user.dao().insertNote(
                MessageDecisionRow(
                    kind = gone.ref.kind,
                    providerId = null,
                    fingerprint = prints.fingerprint,
                    exactPrint = prints.exact,
                    recipe = 1,
                    dateMs = gone.dateMs,
                    binAt = 5,
                    identicalCount = 1,
                    decidedAt = 5,
                    unmatchedSince = 5,
                    changeSeq = 0,
                ),
            )
            file(sms(2), orphan(TIME, null), orphan(null, TIME))

            restore()

            assertEquals(1, sync.allNotes().count { it.binAt != null })
            assertEquals(1, sync.allNotes().count { it.starredAt != null })
        }

    private suspend fun RestoreWorld.onlyFitting(note: BackupRecord.MessageNote): MessageRef {
        val ref =
            sync.store.add(
                storedMms(
                    1,
                    dateMs = TIME + 1_000,
                    parts = listOf(textPart(0, "Made-up words"), filePart(1, shaOf(byteArrayOf(1)), "video/mp4", 9)),
                ),
            )
        val leftOut = FilePart(1, "video/mp4", null, null, null, leftOut = true)
        val record = mms(1, listOf(text(0, "Made-up words"), leftOut))
        file(
            BackupRecord.Mms(
                1,
                record.addresses,
                record.date,
                null,
                record.box,
                true,
                null,
                record.parts,
                null,
                null,
                null,
                null,
                null,
                null,
                "made-up-other",
            ),
            note,
        )
        restore()
        return ref
    }

    @Test
    fun aPictureThatOnlyFitsIsNotMarkedDecidedByAnEmptyNote() =
        world.run {
            val ref = onlyFitting(BackupRecord.MessageNote(n = 1, keptAt = TIME, decidedAt = TIME))

            assertEquals(TIME to null, noteOf(ref)?.keptAt to noteOf(ref)?.decidedAt)
        }

    @Test
    fun aPictureThatOnlyFitsIsNotMarkedDecidedByWhatItWasNotGiven() =
        world.run {
            val ref = onlyFitting(BackupRecord.MessageNote(n = 1, binAt = TIME, decidedAt = TIME))

            assertNull(noteOf(ref)?.decidedAt)
        }
}
