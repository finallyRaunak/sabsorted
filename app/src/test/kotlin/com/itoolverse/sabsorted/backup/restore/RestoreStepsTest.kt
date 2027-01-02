package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileBox
import com.itoolverse.sabsorted.backup.file.FileSendState
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.settings.Theme
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private val PHOTO = byteArrayOf(5, 6, 7, 8)

// A sender as its key is kept: these tests read it from the row of one of its messages.
private const val NOT_THERE = "made-up-key"

class RestoreStepsTest {
    @get:Rule
    internal val world = RestoreWorld()

    private fun two() = arrayOf(sms(1), mms(2, listOf(picturePart(0, PHOTO))), chunk(2, 0, PHOTO))

    private suspend fun RestoreWorld.refOf(body: String): MessageRef = messages().single { it.body == body }.ref

    @Test
    fun restoredMessagesAreOldOnesAndNothingElseHappens() =
        world.run {
            file(
                sms(1, read = false),
                sms(2, box = FileBox.FAILED),
                mms(3, listOf(picturePart(0, PHOTO))),
                chunk(3, 0, PHOTO),
            )

            restore()

            assertEquals(OperationState.DONE, state())
            assertEquals(3, messages().size)
            assertTrue(messages().all { it.subId == null })
            assertTrue(sync.rows().all { it.codeAlerted })
            assertTrue(adding.writes.none { it.startsWith("delete") })
            assertEquals(1, scheduled)
            // When it begins, and again when it runs.
            assertEquals(2, backupsStopped)
        }

    @Test
    fun aMessageThatWasNotSentGetsItsRecordAndIsNotSent() =
        world.run {
            file(sms(1, box = FileBox.FAILED, sendState = FileSendState.UNKNOWN), sms(2, box = FileBox.SENT))

            restore()
            restore()

            val failed = messages().single { it.box == MessageBox.FAILED }
            val send =
                sync.user
                    .sends()
                    .sendsNaming(MessageKind.SMS, failed.ref.id, sync.exactOf(failed))
                    .single()
            assertEquals(SendState.UNKNOWN to failed.ref.id, send.state to send.providerId)
        }

    @Test
    fun withoutItsSettingsRemovalFromTheBinIsSuspended() =
        world.run {
            file(*two())

            assertTrue(engine.begin(look(), withSettings = false))

            val state = sync.phoneState.state.first()
            assertTrue(state.isPurgeSuspended)
            assertNull(state.confirmedBinLimit)
            assertTrue(engine.isUnfinished())
        }

    @Test
    fun settingsOfThisPhoneNeverComeFromAFile() =
        world.run {
            val values =
                mapOf(
                    "theme" to "DARK",
                    "signature_on" to "true",
                    "usage_consent" to "true",
                    "app_lock" to "true",
                    "lock_after" to "FIVE_MINUTES",
                    "lock_code_list" to "false",
                    "backup_folder" to "made-up",
                    "bin_limit" to "nonsense",
                )
            file(sms(1), BackupRecord.Settings(values))
            val before = settings.settings.value

            restore(withSettings = true)

            assertEquals(before.copy(theme = Theme.DARK, signatureOn = true), settings.settings.value)
            // No limit of the file was saved, so removal stays suspended.
            val after = sync.phoneState.state.first()
            assertTrue(after.isPurgeSuspended)
            assertNull(after.confirmedBinLimit)
        }

    @Test
    fun aDamagedFileGivesItsMessagesOnlyOnThePersonsWord() =
        world.run {
            val choice = BackupRecord.MessageNote(n = 1, starredAt = TIME)
            files.file = FakeFile(listOf(manifest(), choice, sms(1), sms(2)), damagedAfter = 1)
            val looked = look() as Looked.Ready

            assertTrue(looked.isDamaged)
            assertFalse(engine.begin(looked, withSettings = true))
            assertTrue(engine.begin(looked, withSettings = true, messagesOnly = true))
            engine.goOn()

            assertEquals(OperationState.DONE, state())
            assertEquals(1, messages().size)
            assertNull(noteOf(messages().single().ref))
            assertTrue(
                sync.phoneState.state
                    .first()
                    .isPurgeSuspended,
            )
        }

    @Test
    fun withoutTheRoleItWaits() =
        world.run {
            file(*two())
            assertTrue(engine.begin(look(), withSettings = false))
            adding.after = { sync.phone.ready = false }

            engine.goOn()

            assertEquals(OperationState.PAUSED to "NO_ROLE", state() to problem())
            sync.phone.ready = true
            adding.after = {}
            engine.goOn()
            assertEquals(OperationState.DONE, state())
            assertEquals(2, messages().size)
        }

    @Test
    fun aFullPhoneStopsItAndItCarriesOn() =
        world.run {
            file(*two())
            assertTrue(engine.begin(look(), withSettings = false))
            free = SPARE_BYTES - 1

            engine.goOn()

            assertEquals(OperationState.PAUSED to "STORAGE_FULL", state() to problem())
            assertEquals(0, messages().size)
            free = Long.MAX_VALUE
            engine.goOn()
            assertEquals(2, messages().size)
        }

    @Test
    fun aFullPhoneIsNotEvenCounted() =
        world.run {
            file(sms(1))
            free = SPARE_BYTES - 1

            assertEquals(RestoreProblem.STORAGE_FULL, (look() as Looked.Unable).problem)
        }

    @Test
    fun anotherFileUnderTheSameNameIsNotTaken() =
        world.run {
            file(sms(1))
            assertTrue(engine.begin(look(), withSettings = false))
            files.file = FakeFile(listOf(manifest(), sms(1, "Made-up other")), id = byteArrayOf(9))

            engine.goOn()

            assertEquals(OperationState.PAUSED to "FILE_UNREADABLE", state() to problem())
            assertEquals(0, messages().size)
        }

    @Test
    fun aFileThatChangesWhileItRunsAddsNothingElse() =
        world.run {
            file(sms(1), BackupRecord.MessageNote(n = 1, starredAt = TIME))
            assertTrue(engine.begin(look(), withSettings = false))
            val other = FakeFile(listOf(manifest(), sms(1, "Made-up other")))
            files.onRead = { read -> if (read == 3) files.file = other }

            engine.goOn()

            assertEquals(OperationState.PAUSED, state())
            assertEquals(0, messages().size)
        }

    @Test
    fun anotherRestoreEndsTheOneBefore() =
        world.run {
            file(sms(1))
            assertTrue(engine.begin(look(), withSettings = false))
            assertTrue(engine.begin(look(), withSettings = false))

            engine.goOn()

            val states =
                sync.user
                    .restores()
                    .all()
                    .map {
                        sync.user
                            .sends()
                            .operation(it.operationId)
                            ?.state
                    }
            assertEquals(setOf(OperationState.FAILED, OperationState.DONE), states.toSet())
            assertEquals(1, messages().size)
        }

    @Test
    fun aPictureLeftHalfWrittenIsFoundByItsIdAlone() =
        world.run {
            val stranger =
                com.itoolverse.sabsorted.data.fake
                    .storedMms(1, box = MessageBox.DRAFT)
            sync.store.add(stranger)
            file(*two())
            assertTrue(engine.begin(look(), withSettings = false))
            adding.after = { if (it == "insertPart") sync.phone.ready = false }
            engine.goOn()
            assertEquals(1, messages().count { it.box == MessageBox.DRAFT && it.ref != stranger.ref })

            sync.phone.ready = true
            adding.after = {}
            engine.goOn()

            assertEquals(OperationState.DONE, state())
            assertEquals(listOf(stranger.ref), messages().filter { it.box == MessageBox.DRAFT }.map { it.ref })
            assertEquals(3, messages().size)
        }

    @Test
    fun aMessageThatArrivesInTheMiddleIsLeftAlone() =
        world.run {
            file(*two())
            assertTrue(engine.begin(look(), withSettings = false))
            val arrived = storedSms(1, body = "Made-up arrival", dateMs = TIME + 99_000)
            adding.after = { write ->
                if (write == "insertSms") sync.store.add(arrived)
            }

            engine.goOn()

            assertEquals(3, messages().size)
            assertFalse(messages().single { it.ref == arrived.ref }.isRead)
        }

    @Test
    fun choicesGoToTheirMessagesAndThePhonesOwnStay() =
        world.run {
            val mine = storedSms(1, body = "Made-up message 1", dateMs = TIME + 1_000)
            sync.arrive(mine)
            sync.addNote(mine) { it.copy(starredAt = 5) }
            file(
                sms(1),
                sms(2),
                BackupRecord.MessageNote(n = 1, starredAt = TIME, binAt = TIME),
                BackupRecord.MessageNote(n = 2, starredAt = TIME, binAt = TIME, decidedAt = TIME),
            )

            restore()

            val kept = checkNotNull(noteOf(mine.ref))
            assertEquals(5L to null, kept.starredAt to kept.binAt)
            val added = checkNotNull(noteOf(refOf("Made-up message 2")))
            assertEquals(TIME, added.starredAt)
            assertEquals(sync.phone.now, added.binAt)
            assertEquals(1, added.identicalCount)
            assertEquals(MessagePlace.BIN, sync.rowOf(refOf("Made-up message 2")).placement)
        }

    @Test
    fun namesAreReadInAnyCaseAndUnknownOnesAreCounted() =
        world.run {
            file(
                sms(1),
                sms(2),
                BackupRecord.SpamNote("words", "lottery", TIME),
                BackupRecord.SpamNote("made_up", "lottery", TIME),
                BackupRecord.MessageNote(n = 1, correctedCategory = "money"),
                BackupRecord.MessageNote(n = 2, correctedCategory = "made_up", starredAt = TIME),
            )

            restore()

            val first = checkNotNull(noteOf(refOf("Made-up message 1")))
            val second = checkNotNull(noteOf(refOf("Made-up message 2")))
            assertEquals(Category.MONEY, first.correctedCategory)
            assertEquals(null to TIME, second.correctedCategory to second.starredAt)
            assertTrue(checkNotNull(first.decidedSeq) < checkNotNull(second.decidedSeq))
            assertEquals(
                listOf(SpamRuleType.WORDS),
                sync.user
                    .dao()
                    .spamRules()
                    .map { it.ruleType },
            )
            assertEquals(2, engine.progress.first().choicesSkipped)
        }

    @Test
    fun ofTwinsNoMoreAreBinnedThanTheFileHad() =
        world.run {
            val twin = storedSms(1, body = "Made-up twin", dateMs = TIME)
            val other = storedSms(2, body = "Made-up twin", dateMs = TIME)
            sync.arrive(twin, other)
            sync.addNote(other) { it.copy(binAt = 7, decidedAt = 7) }
            file(
                sms(1, "Made-up twin", date = TIME),
                sms(2, "Made-up twin", date = TIME),
                BackupRecord.MessageNote(n = 1, binAt = TIME),
            )

            restore()

            assertEquals(1, sync.allNotes().count { it.binAt != null })
        }

    @Test
    fun aChoiceForAMessageTheFileLacksWaits() =
        world.run {
            val print = "made-up-print"
            file(
                sms(1),
                BackupRecord.MessageNote(
                    kind = MessageKind.SMS.name,
                    fingerprint = "made-up-fingerprint",
                    exactPrint = print,
                    date = TIME,
                    starredAt = TIME,
                ),
            )

            restore()
            restore()

            assertEquals(1, sync.allNotes().count { it.exactPrint == print && it.providerId == null })
        }

    @Test
    fun spamRulesOfTheFileMoveNoMessageThatShowsAndABlockDoes() =
        world.run {
            val shown = storedSms(1, body = "Made-up lottery words", dateMs = TIME)
            sync.arrive(shown)
            val key = checkNotNull(sync.rowOf(shown.ref).senderKey)
            file(
                sms(1, "Made-up lottery words, again"),
                BackupRecord.SpamNote(SpamRuleType.SENDER.name, key, TIME),
                BackupRecord.SpamNote(SpamRuleType.WORDS.name, "lottery", TIME),
                BackupRecord.SenderNote(key, SenderList.BLOCKED.name, TIME),
                BackupRecord.SenderNote(NOT_THERE, SenderList.BLOCKED.name, TIME),
            )

            restore()

            assertEquals(MessagePlace.BLOCKED, sync.rowOf(shown.ref).placement)
            assertEquals(MessagePlace.BLOCKED, sync.rowOf(refOf("Made-up lottery words, again")).placement)
            assertEquals(
                setOf(key, NOT_THERE),
                sync.user
                    .dao()
                    .senderRules()
                    .mapTo(HashSet()) { it.senderKey },
            )
            assertEquals(2, engine.progress.first().blockedSenders)
        }

    @Test
    fun theLaterOfBlockedAndTrustedWinsAndARemovedRuleStaysRemoved() =
        world.run {
            sync.user.dao().upsertSenderRule(
                com.itoolverse.sabsorted.data.user
                    .SenderRuleRow(phoneSender(5), SenderList.MUTED, 1, 2, 0),
            )
            sync.user.dao().upsertSenderRule(
                com.itoolverse.sabsorted.data.user
                    .SenderRuleRow(phoneSender(6), SenderList.BLOCKED, 1, null, 0),
            )
            file(
                BackupRecord.SenderNote(phoneSender(5), SenderList.MUTED.name, 9),
                BackupRecord.SenderNote(phoneSender(6), SenderList.TRUSTED.name, 9),
            )

            restore()

            val rules =
                sync.user
                    .dao()
                    .senderRules()
                    .associateBy { it.senderKey to it.list }
            assertNotNull(rules.getValue(phoneSender(5) to SenderList.MUTED).removedAt)
            assertEquals(9L, rules.getValue(phoneSender(6) to SenderList.BLOCKED).removedAt)
            assertNull(rules.getValue(phoneSender(6) to SenderList.TRUSTED).removedAt)
        }

    @Test
    fun afterADeathNothingThatShowsHasMoved() =
        world.run {
            val shown = storedSms(1, body = "Made-up lottery words", dateMs = TIME)
            sync.arrive(shown)
            val key = checkNotNull(sync.rowOf(shown.ref).senderKey)
            file(
                BackupRecord.SpamNote(SpamRuleType.SENDER.name, key, TIME),
                BackupRecord.SpamNote(SpamRuleType.WORDS.name, "lottery", TIME),
            )
            assertTrue(engine.begin(look(), withSettings = false))
            sync.keep("before")
            var at = 0
            do {
                sync.back("before")
                restart()
                sync.driver.dieAt = sync.driver.steps + ++at
                val isDone = runCatching { engine.goOn() }.isSuccess && !sync.driver.died
                restart()
                sync.pass.run()
                sync.rebuild.run()
                assertEquals("after step $at", MessagePlace.INBOX, sync.rowOf(shown.ref).placement)
            } while (!isDone)
        }

    @Test
    fun aKeyThatCanNoLongerBeReadAsksForThePassphraseAgain() =
        world.run {
            files.isProtected = true
            file(*two())
            assertTrue(engine.begin(look(), withSettings = false))
            restart()
            files.canUnwrap = false

            engine.goOn()

            assertEquals(OperationState.PAUSED to "PASSPHRASE_NEEDED", state() to problem())
            files.canUnwrap = true
            assertTrue(engine.unlock(com.itoolverse.sabsorted.backup.file.Unlock.None))
            engine.goOn()
            assertEquals(OperationState.DONE, state())
            assertTrue(files.keys.isEmpty())
        }

    @Test
    fun noKeyIsLeftAfterAnyEnd() =
        world.run {
            files.isProtected = true
            file(sms(1))
            look()
            assertTrue(files.keys.isEmpty())
            assertTrue(engine.begin(look(), withSettings = false))
            assertTrue(engine.begin(look(), withSettings = false))
            assertEquals(1, files.keys.size)

            engine.stop()

            assertTrue(files.keys.isEmpty())
        }

    @Test
    fun aPhoneStateThatCannotBeSavedBeginsNothing() =
        world.run {
            file(sms(1))
            val looked = look()
            val before = sync.phoneState.state.first()
            sync.phoneState.writable = false

            assertFalse(engine.begin(looked, withSettings = false))

            assertEquals(
                0,
                sync.user
                    .restores()
                    .all()
                    .size,
            )
            assertEquals(before, sync.phoneState.state.first())
        }
}
