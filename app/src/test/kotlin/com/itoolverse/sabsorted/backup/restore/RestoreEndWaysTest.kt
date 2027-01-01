// How a restore can end and what it leaves: automatic removal, blocks and their count, and what is not read.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.MAX_ATTACHMENT_BYTES
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val WITH_LIMIT = BackupRecord.Settings(mapOf("bin_limit" to BinLimit.DAYS_30.name))

class RestoreEndWaysTest {
    @get:Rule
    internal val world = RestoreWorld()

    private suspend fun RestoreWorld.confirmed() {
        sync.phoneState.update {
            it.copy(purgeSuspended = false, restoreSuspendsPurge = false, confirmedBinLimit = BinLimit.DAYS_30)
        }
    }

    private suspend fun RestoreWorld.isSuspended() =
        sync.phoneState.state
            .first()
            .isPurgeSuspended

    @Test
    fun onlyAFinishWithTheFilesLimitSavedLiftsTheSuspension() =
        world.run {
            file(sms(1), WITH_LIMIT)
            confirmed()

            restore(withSettings = true)

            assertEquals("DONE" to false, state().toString() to isSuspended())
        }

    // The clock's jump, reset settings and a file set aside suspend by a flag that is not a restore's to lift.
    @Test
    fun aSuspensionFromBeforeOrFromWhileItRanStays() =
        world.run {
            listOf(false, true).forEach { isFromBefore ->
                sync.store.clear()
                confirmed()
                file(sms(1), WITH_LIMIT)
                if (isFromBefore) sync.phoneState.update { it.copy(purgeSuspended = true) }
                check(engine.begin(look(), withSettings = true))
                var isDone = false
                files.onRead = {
                    if (!isFromBefore && !isDone) {
                        isDone = true
                        runBlocking { sync.phoneState.update { it.copy(purgeSuspended = true) } }
                    }
                }

                engine.goOn()

                val after = sync.phoneState.state.first()
                assertEquals(
                    "from before $isFromBefore",
                    listOf(true, false, true),
                    listOf(after.purgeSuspended, after.restoreSuspendsPurge, after.isPurgeSuspended),
                )
                assertEquals(BinLimit.DAYS_30, after.confirmedBinLimit)
                files.onRead = {}
            }
        }

    @Test
    fun everyOtherEndLeavesRemovalSuspended() =
        world.run {
            val ends: List<Pair<String, suspend () -> Unit>> =
                listOf(
                    "no settings in the file" to {
                        file(sms(1))
                        restore(withSettings = true)
                    },
                    "not asked for them" to {
                        file(sms(1), WITH_LIMIT)
                        restore()
                    },
                    "messages only" to {
                        file(sms(1), WITH_LIMIT)
                        restore(withSettings = true, messagesOnly = true)
                    },
                    "no role" to {
                        file(sms(1), WITH_LIMIT)
                        check(engine.begin(look(), withSettings = true))
                        sync.phone.ready = false
                        engine.goOn()
                        sync.phone.ready = true
                    },
                    "the app ended" to {
                        file(sms(1), WITH_LIMIT)
                        check(engine.begin(look(), withSettings = true))
                        adding.dieAt = adding.steps + 1
                        runCatching { engine.goOn() }
                        adding.dieAt = Int.MAX_VALUE
                        restart()
                    },
                    "the file is broken" to {
                        file(sms(1), WITH_LIMIT)
                        check(engine.begin(look(), withSettings = true))
                        files.file = FakeFile(files.file.records, damagedAfter = 1)
                        engine.goOn()
                    },
                )
            ends.forEach { (name, end) ->
                sync.store.clear()
                confirmed()
                end()
                assertTrue(name, isSuspended())
            }
        }

    @Test
    fun aRemovedBlockIsNotTakenAgainAndOnlyBlocksAreCounted() =
        world.run {
            sync.user.dao().upsertSenderRule(SenderRuleRow(phoneSender(5), SenderList.BLOCKED, 1, 2, 0))
            file(
                BackupRecord.SenderNote(phoneSender(5), SenderList.BLOCKED.name, 9),
                BackupRecord.SenderNote(phoneSender(6), SenderList.MUTED.name, 9),
                BackupRecord.SenderNote(phoneSender(7), SenderList.TRUSTED.name, 9),
            )

            restore()

            val removed = rule(phoneSender(5), SenderList.BLOCKED)
            assertEquals(2L to 0, removed?.removedAt to lastState().blockedSenders)
        }

    private suspend fun RestoreWorld.rule(
        sender: String,
        list: SenderList,
    ) = sync.user
        .dao()
        .senderRules()
        .firstOrNull { it.senderKey == sender && it.list == list }

    @Test
    fun theCountOfBlocksIsTheSameAfterAnEnd() =
        world.run {
            file(
                sms(1),
                BackupRecord.SenderNote(phoneSender(5), SenderList.BLOCKED.name, 9),
                BackupRecord.SenderNote(phoneSender(6), SenderList.BLOCKED.name, 9),
            )
            check(engine.begin(look(), withSettings = false))
            adding.dieAt = adding.steps + 1
            runCatching { engine.goOn() }
            adding.dieAt = Int.MAX_VALUE
            restart()

            engine.goOn()

            assertEquals(2, lastState().blockedSenders)
        }

    @Test
    fun whicheverOfABlockAndATrustIsEarlierIsKeptAsRemoved() =
        world.run {
            sync.user.dao().upsertSenderRule(SenderRuleRow(phoneSender(5), SenderList.TRUSTED, 1, null, 0))
            sync.user.dao().upsertSenderRule(SenderRuleRow(phoneSender(6), SenderList.TRUSTED, 9, null, 0))
            file(
                BackupRecord.SenderNote(phoneSender(5), SenderList.BLOCKED.name, 9),
                BackupRecord.SenderNote(phoneSender(6), SenderList.BLOCKED.name, 1),
            )

            restore()

            assertEquals(9L, rule(phoneSender(5), SenderList.TRUSTED)?.removedAt)
            assertNull(rule(phoneSender(5), SenderList.BLOCKED)?.removedAt)
            assertEquals(9L, rule(phoneSender(6), SenderList.BLOCKED)?.removedAt)
        }

    @Test
    fun theFilesNotesWaitUntilThoseOfThePhoneHaveHadTheirTurn() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, starredAt = TIME))
            unmatchedEnd = PassEnd.FAILED

            restore()

            assertEquals("PAUSED" to "STORE_UNREADABLE", state().toString() to problem())
            assertTrue(sync.allNotes().isEmpty())
            unmatchedEnd = null
            engine.goOn()
            assertEquals(TIME, sync.allNotes().single().starredAt)
        }

    @Test
    fun whatNothingElseCatchesPausesTheRun() =
        world.run {
            file(sms(1))
            check(engine.begin(look(), withSettings = false))
            files.onRead = { error("made up") }

            engine.goOn()

            assertEquals("PAUSED", state().toString())
            assertTrue(look() is Looked.Unable)
        }

    @Test
    fun aFileChangedUnderTheRunIsNotReadableRatherThanBroken() =
        world.run {
            file(sms(1))
            check(engine.begin(look(RestoreSource.XML), withSettings = false))
            var reads = 0
            files.onRead = { if (++reads == 2) throw BackupFileException(FileProblem.DAMAGED) }

            engine.goOn()

            assertEquals("PAUSED" to "FILE_UNREADABLE", state().toString() to problem())
        }

    @Test
    fun aPictureLimitTheFileDoesNotNameFollowsTheNetwork() =
        world.run {
            settings.settings.value = settings.settings.value.copy(pictureSizeLimitKb = 300)
            file(sms(1), WITH_LIMIT)

            restore(withSettings = true)

            assertNull(settings.settings.value.pictureSizeLimitKb)
        }

    @Test
    fun aMessageTheDeletedOnesIdWasGivenToWhileAddingGetsNothing() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, binAt = TIME))
            var isDone = false
            adding.after = { name ->
                if (name == "insertSms" && !isDone) {
                    isDone = true
                    val ref = runBlocking { messages().single().ref }
                    sync.store.remove(ref)
                    sync.store.add(storedSms(ref.id, body = "Made-up arrival", dateMs = TIME + 90_000))
                }
            }

            restore()

            val (arrival, ofFile) = messages().partition { it.body == "Made-up arrival" }
            assertNull(noteOf(arrival.single().ref)?.binAt)
            assertEquals(1, ofFile.size)
        }

    @Test
    fun theTextsOfOneMessageHaveOneLimit() {
        val half = (MAX_ATTACHMENT_BYTES / 2 + 1).toInt()
        val parts = (0..1).map { FilePart(it, "text/plain", null, null, half.toLong()) }
        val assembler =
            Assembler(
                object : PartsTaker {
                    override suspend fun message(message: FileMessage) = Unit
                },
            )

        assertThrows(BackupFileException::class.java) {
            runBlocking {
                assembler.take(mms(1, parts))
                assembler.take(chunk(1, 0, ByteArray(half)))
                assembler.take(chunk(1, 1, ByteArray(half)))
            }
        }
    }
}
