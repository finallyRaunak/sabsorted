package com.itoolverse.sabsorted.removal

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.fake.copy
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.StoredPart
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MINUTE_MS = 60_000L

class AutomaticRemovalTest {
    @get:Rule(order = 0)
    val sync = SyncWorld()

    @get:Rule(order = 1)
    val folder = TemporaryFolder()

    private val world by lazy { RemovalWorld(sync, folder.root) }

    /** One message in the bin, confirmed limit, [after] time gone by without a jump. */
    private suspend fun binnedAndWaited(after: Long = 31 * DAY): com.itoolverse.sabsorted.data.model.StoredMessage {
        world.confirmed()
        val message = world.arrive(1)
        world.binned(message)
        world.pass(after)
        return message
    }

    private suspend fun isThere() = world.bodies().isNotEmpty()

    private suspend fun run() = world.removal.emptyDue()

    @Test
    fun `a message is removed once it was in the bin for the limit, not before`() =
        runBlocking<Unit> {
            binnedAndWaited(30 * DAY - 1)
            run()
            assertTrue(isThere())

            world.pass(1)
            run()

            assertFalse(isThere())
            assertTrue(world.work().isEmpty())
        }

    @Test
    fun `without a confirmed limit nothing is removed, and no limit is the default`() =
        runBlocking<Unit> {
            binnedAndWaited()
            sync.phoneState.update { it.copy(confirmedBinLimit = null) }

            run()

            assertTrue(isThere())
            assertEquals(RemovalWait.LIMIT_NOT_CONFIRMED, world.removal.waitsBecause())
            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))
            run()
            assertFalse(isThere())
        }

    @Test
    fun `settings that differ, cannot be read, or say never remove nothing`() =
        runBlocking<Unit> {
            binnedAndWaited()

            world.settings.values.value =
                world.settings.values.value
                    .copy(binLimit = BinLimit.DAYS_7)
            run()
            assertTrue(isThere())

            world.settings.readable = false
            run()
            assertEquals(RemovalWait.SETTINGS, world.removal.waitsBecause())
            assertTrue(isThere())
            assertFalse(world.removal.confirmLimit(BinLimit.DAYS_30))

            world.settings.readable = true
            assertTrue(world.removal.confirmLimit(BinLimit.NEVER))
            run()
            assertTrue(isThere())
            assertNull(world.removal.waitsBecause())
        }

    @Test
    fun `suspended removal waits for the person`() =
        runBlocking<Unit> {
            binnedAndWaited()
            sync.phoneState.update { it.copy(purgeSuspended = true) }

            run()

            assertTrue(isThere())
            assertEquals(RemovalWait.SUSPENDED, world.removal.waitsBecause())
        }

    @Test
    fun `a limit confirmed while a restore runs does not lift the hold of that restore`() =
        runBlocking<Unit> {
            binnedAndWaited()
            sync.phoneState.update { it.copy(restoreSuspendsPurge = true) }
            world.isRestoring = true
            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))

            world.isRestoring = false
            run()
            assertTrue(isThere())

            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))
            run()
            assertFalse(isThere())
        }

    @Test
    fun `the first start confirms the default and nothing else`() =
        runBlocking<Unit> {
            world.appStarts()
            assertEquals(BinLimit.DAYS_30, world.phoneStateNow().confirmedBinLimit)

            val lost =
                listOf(
                    world.phoneStateNow().copy(confirmedBinLimit = null, purgeSuspended = true),
                    world.phoneStateNow().copy(confirmedBinLimit = null, settingsWereReset = true),
                    world.phoneStateNow().copy(confirmedBinLimit = null, phoneStateWasReset = true),
                    world.phoneStateNow().copy(confirmedBinLimit = null, userDataSetAsideAt = 5),
                )
            lost.forEach { state ->
                sync.phoneState.update { state }
                world.appStarts()
                assertNull(world.phoneStateNow().confirmedBinLimit)
            }

            sync.phoneState.update { it.copy(userDataSetAsideAt = null) }
            world.settings.values.value =
                world.settings.values.value
                    .copy(binLimit = BinLimit.DAYS_7)
            world.appStarts()
            assertNull(world.phoneStateNow().confirmedBinLimit)
        }

    @Test
    fun `an unfinished restore pauses it, and it goes on afterwards`() =
        runBlocking<Unit> {
            binnedAndWaited()
            var isAsked = false
            world.before = {
                if (it == "forget") {
                    isAsked = true
                    world.isRestoring = true
                }
            }

            world.watched { run() }

            assertTrue(isAsked)
            assertTrue(isThere())
            assertEquals(OperationState.PAUSED, world.work().single().state)

            world.before = {}
            world.removal.weekly()
            assertTrue(isThere())

            world.isRestoring = false
            world.removal.weekly()
            assertFalse(isThere())
        }

    @Test
    fun `a jump forward of days holds removal for a day, and a second jump starts the day again`() =
        runBlocking<Unit> {
            binnedAndWaited(28 * DAY)
            run()
            world.phone.now += 3 * DAY

            run()
            assertTrue("held", isThere())
            assertEquals(RemovalWait.CLOCK, world.removal.waitsBecause())

            world.pass(23 * HOUR)
            world.phone.now += 2 * HOUR
            run()
            world.pass(23 * HOUR)
            run()
            assertTrue("held again", isThere())

            world.pass(HOUR)
            run()
            assertFalse(isThere())
            assertNull(world.phoneStateNow().jump)
        }

    @Test
    fun `a clock set exactly one day on, or more, removes nothing before a day has gone`() =
        runBlocking<Unit> {
            val message = binnedAndWaited(29 * DAY + HOUR)
            world.clock.note()

            for (jump in listOf(DAY, 1L, 7 * DAY)) {
                world.phone.now += jump
                run()
                assertNotNull("after $jump", world.now(message.ref))
            }
            world.pass(DAY - 1)
            run()
            assertNotNull(world.now(message.ref))
        }

    @Test
    fun `small steps of the clock that add up to days do not empty the bin`() =
        runBlocking<Unit> {
            binnedAndWaited(28 * DAY + 2 * HOUR)
            world.clock.note()

            repeat(3) {
                world.phone.now += DAY - HOUR
                run()
            }

            assertTrue(isThere())
            world.pass(DAY)
            run()
            assertFalse(isThere())
        }

    @Test
    fun `a jump of more than a week suspends, also across a restart`() =
        runBlocking<Unit> {
            binnedAndWaited(DAY)
            world.boot++
            world.elapsed = HOUR
            world.phone.now += 60 * DAY

            run()
            world.pass(2 * DAY)
            run()

            assertTrue(isThere())
            assertTrue(world.phoneStateNow().purgeSuspended)
        }

    @Test
    fun `a jump nobody noted yet stops a removal that an earlier run left`() =
        runBlocking<Unit> {
            val message = binnedAndWaited()
            world.isDownloadBusy = true
            world.before = { if (it == "forget") world.isRestoring = true }
            world.watched { run() }
            world.before = {}
            world.isRestoring = false
            world.boot++
            world.elapsed = HOUR
            world.phone.now += 3 * DAY

            world.removal.recover()

            assertNotNull(world.now(message.ref))
        }

    @Test
    fun `when the clock's bookkeeping cannot be saved nothing is removed`() =
        runBlocking<Unit> {
            binnedAndWaited()
            sync.phoneState.writable = false

            run()

            assertTrue(isThere())
        }

    @Test
    fun `what was binned while the clock was behind counts its days from the correction`() =
        runBlocking<Unit> {
            world.confirmed()
            val message = world.arrive(1)
            world.pass(HOUR)
            // The clock is set far back, the message is binned, and later the clock is right again.
            world.phone.now -= 100 * DAY
            run()
            world.binned(message)
            val wrong = checkNotNull(sync.noteAt(message.ref)?.binAt)
            world.pass(HOUR)
            world.phone.now += 100 * DAY
            run()

            val corrected = checkNotNull(sync.noteAt(message.ref)?.binAt)
            assertEquals(world.phone.now, corrected)
            assertTrue(corrected > wrong)
            assertNull(world.phoneStateNow().binStep)
            assertTrue(isThere())

            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))
            world.pass(2 * DAY)
            run()
            assertTrue(isThere())
            world.pass(29 * DAY)
            run()
            assertFalse(isThere())
        }

    @Test
    fun `old codes that were read move to the bin, and only those`() =
        runBlocking<Unit> {
            world.confirmed()
            val old = world.phone.now - 2 * DAY

            val read = world.arrive(1, code(1), old, isRead = true)
            val unread = world.arrive(2, code(2), old)
            val fresh = world.arrive(3, code(3), world.phone.now - HOUR, isRead = true)
            val starred = world.arrive(4, code(4), old, isRead = true)
            val kept = world.arrive(5, code(5), old, isRead = true)
            val plain = world.arrive(6, "Made-up line with no code.", old, isRead = true)
            sync.decisions.setStarred(sync.handle(starred), true)
            world.binned(kept)
            world.restore(kept)

            world.removal.binOldCodes()
            assertNull(sync.noteAt(read.ref)?.binAt)

            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            world.removal.binOldCodes()

            assertNotNull(sync.noteAt(read.ref)?.binAt)
            listOf(unread, fresh, starred, kept, plain).forEach {
                assertNull("${it.ref.id}", sync.noteAt(it.ref)?.binAt)
            }
            assertEquals(6, world.bodies().size)
            assertTrue(world.deleted.isEmpty())
        }

    @Test
    fun `a code moves to the bin only once it is more than 24 hours old`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val under = world.arrive(1, code(1), world.phone.now - DAY + MINUTE_MS, isRead = true)
            val over = world.arrive(2, code(2), world.phone.now - DAY - MINUTE_MS, isRead = true)

            world.removal.binOldCodes()

            assertNull("a minute under", sync.noteAt(under.ref)?.binAt)
            assertNotNull("a minute over", sync.noteAt(over.ref)?.binAt)
        }

    // Its stars and take-outs may not be on the messages yet.
    @Test
    fun `no code moves while a restore is unfinished, or when that cannot be told`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message = world.arrive(1, code(1), world.phone.now - 2 * DAY, isRead = true)

            world.isRestoring = true
            world.removal.binOldCodes()
            assertNull(sync.noteAt(message.ref)?.binAt)

            world.isRestoring = false
            world.isRestoreUnknown = true
            world.removal.binOldCodes()
            assertNull(sync.noteAt(message.ref)?.binAt)

            world.isRestoreUnknown = false
            world.removal.binOldCodes()
            assertNotNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `no code moves while the clock is held or the role is gone`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message =
                world.arrive(1, "482915 is your OTP to sign in. Do not share it.", world.phone.now, isRead = true)
            world.phone.now += 3 * DAY

            world.removal.binOldCodes()
            assertNull(sync.noteAt(message.ref)?.binAt)

            world.pass(2 * DAY)
            world.phone.ready = false
            world.removal.binOldCodes()
            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a code moved to codes by the person, and one of a contact, are not binned`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val old = world.phone.now - 2 * DAY
            val moved = world.arrive(1, "Made-up line: your ref is 482915.", old, isRead = true)
            sync.decisions.moveTo(sync.handle(moved), com.itoolverse.sabsorted.parser.Category.OTP, false)
            sync.catchUp.run()
            val person = world.arrive(2, "482916 is your OTP to sign in. Do not share it.", old, isRead = true)
            sync.decisions.moveTo(sync.handle(person), com.itoolverse.sabsorted.parser.Category.PEOPLE, false)
            sync.catchUp.run()

            world.removal.binOldCodes()

            assertNull(sync.noteAt(moved.ref)?.binAt)
            assertNull(sync.noteAt(person.ref)?.binAt)
        }

    @Test
    fun `a message that is not in the bin is never due`() =
        runBlocking<Unit> {
            world.confirmed()
            sync.store.add(storedSms(id = 9, dateMs = world.phone.now))
            world.pass(100 * DAY)

            run()

            assertEquals(1, world.bodies().size)
        }

    @Test
    fun `a code of a minute ago is not binned after a jump of more than a week`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message = world.arrive(1, code(1), world.phone.now - MINUTE_MS, isRead = true)
            world.phone.now += 8 * DAY

            world.removal.binOldCodes()

            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a code starred, moved or kept while the run is on is not binned`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val old = world.phone.now - 2 * DAY
            val starred = world.arrive(1, code(1), old, isRead = true)
            val moved = world.arrive(2, code(2), old, isRead = true)
            val kept = world.arrive(3, code(3), old, isRead = true)
            world.before = {
                if (it == "bin") {
                    runBlocking {
                        sync.decisions.setStarred(sync.handle(starred), true)
                        sync.decisions.moveTo(sync.handle(moved), Category.PEOPLE, false)
                        world.binned(kept)
                        world.restore(kept)
                    }
                }
            }

            world.watched { world.removal.binOldCodes() }

            listOf(starred, moved, kept).forEach { assertNull("${it.ref.id}", sync.noteAt(it.ref)?.binAt) }
        }

    @Test
    fun `a code the rules do not take for one is not binned`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message = world.arrive(1, code(1), world.phone.now - 2 * DAY, isRead = true)
            sync.derived.useWriterConnection { connection ->
                connection.usePrepared("UPDATE message SET rule_category = 'PEOPLE'") { it.step() }
            }
            assertEquals(Category.PEOPLE, sync.rowOf(message.ref).ruleCategory)

            world.removal.binOldCodes()

            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a code with a starred note that waits for it is not binned`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message = world.arrive(1, code(1), world.phone.now - 2 * DAY, isRead = true)
            sync.addNote(message, providerId = null) { it.copy(starredAt = 1) }

            world.removal.binOldCodes()

            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a code sorted while a part could not be read is not binned by that sorting`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val old = world.phone.now - 2 * DAY

            fun picture(other: StoredPart) =
                storedMms(id = 5, dateMs = old, parts = listOf(textPart(0, code(1)), other)).copy(isRead = true)
            val message = picture(filePart(1, null, byteLength = 0))
            sync.arrive(message)
            assertEquals(Category.OTP, sync.rowOf(message.ref).category)
            // Read whole since, and not sorted again: what is there now may be something else.
            sync.store.replace(message.ref, picture(filePart(1, "ab12")))

            world.removal.binOldCodes()

            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a limit raised in the middle of a run keeps what is not due under it`() =
        runBlocking<Unit> {
            binnedAndWaited()
            world.before = {
                if (it == "forget") {
                    world.settings.values.value =
                        world.settings.values.value
                            .copy(binLimit = BinLimit.DAYS_90)
                    runBlocking { sync.phoneState.update { phone -> phone.copy(confirmedBinLimit = BinLimit.DAYS_90) } }
                }
            }

            world.watched { run() }

            assertTrue(isThere())
        }

    @Test
    fun `an unfinished removal does not go on when the clock's note cannot be saved`() =
        runBlocking<Unit> {
            binnedAndWaited()
            world.before = { if (it == "forget") world.isRestoring = true }
            world.watched { run() }
            world.before = {}
            world.isRestoring = false
            sync.phoneState.writable = false

            world.removal.recover()

            assertTrue(isThere())
        }

    @Test
    fun `a jump in the middle of a run stops it`() =
        runBlocking<Unit> {
            binnedAndWaited()
            world.before = { if (it == "forget") world.phone.now += 3 * DAY }

            world.watched { run() }

            assertTrue(isThere())
        }

    @Test
    fun `a second jump of less than a day starts the hold again`() =
        runBlocking<Unit> {
            binnedAndWaited(28 * DAY)
            run()
            world.phone.now += 3 * DAY
            run()
            // Less than a day since the run before, so only the hold's starting again can keep it.
            world.pass(20 * HOUR)
            world.phone.now += 2 * HOUR
            run()

            world.pass(5 * HOUR)
            run()

            assertTrue(isThere())
        }

    @Test
    fun `a correction that falls short after a restart keeps the step, and the days count from it`() =
        runBlocking<Unit> {
            world.confirmed()
            val message = world.arrive(1)
            world.pass(HOUR)
            world.phone.now -= 100 * DAY
            run()
            world.binned(message)
            world.boot++
            world.elapsed = HOUR
            world.pass(HOUR)
            world.phone.now += 70 * DAY

            run()

            assertNotNull(world.phoneStateNow().binStep)
            assertEquals(world.phone.now, sync.noteAt(message.ref)?.binAt)
            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))
            world.pass(2 * DAY)
            run()
            assertTrue(isThere())
        }

    private fun code(number: Int) = "48291$number is your OTP to sign in. Do not share it."

    @Test
    fun `what was binned while the clock was partly corrected counts from the next correction`() =
        runBlocking<Unit> {
            world.confirmed()
            world.phone.now -= 100 * DAY
            run()
            world.phone.now += 70 * DAY
            run()
            val message = world.arrive(1)
            world.binned(message)
            world.pass(HOUR)
            world.phone.now += 30 * DAY
            run()

            assertEquals(world.phone.now, sync.noteAt(message.ref)?.binAt)
            assertNull(world.phoneStateNow().binStep)
        }

    @Test
    fun `a restore's hold on the bin is waited for, and confirming the limit lifts both holds`() =
        runBlocking<Unit> {
            binnedAndWaited()
            sync.phoneState.update { it.copy(restoreSuspendsPurge = true) }

            run()
            assertTrue(isThere())
            assertEquals(RemovalWait.SUSPENDED, world.removal.waitsBecause())

            sync.phoneState.update { it.copy(purgeSuspended = true) }
            assertTrue(world.removal.confirmLimit(BinLimit.DAYS_30))
            assertFalse(world.phoneStateNow().purgeSuspended)
            assertFalse(world.phoneStateNow().restoreSuspendsPurge)
            run()
            assertFalse(isThere())
        }

    @Test
    fun `the first start confirms nothing while a restore holds the bin`() =
        runBlocking<Unit> {
            sync.phoneState.update { it.copy(restoreSuspendsPurge = true) }

            world.appStarts()

            assertNull(world.phoneStateNow().confirmedBinLimit)
        }

    // Something holds the decision lock as removal comes to it, and changes what removal looked at before.
    @Test
    fun `a limit changed between the last look and the lock keeps the message`() =
        runBlocking<Unit> {
            binnedAndWaited()
            var change: Deferred<Unit>? = null
            world.before = {
                if (it == "forget" && change == null) {
                    change =
                        CoroutineScope(Dispatchers.Unconfined).async {
                            sync.decisionLock.withLock {
                                delay(200)
                                world.settings.values.value =
                                    world.settings.values.value
                                        .copy(binLimit = BinLimit.NEVER)
                            }
                        }
                }
            }

            world.watched { run() }
            checkNotNull(change).await()

            assertTrue(isThere())
        }

    @Test
    fun `a sender moved out of Codes while the run is on keeps the code`() =
        runBlocking<Unit> {
            world.confirmed()
            world.settings.values.value =
                world.settings.values.value
                    .copy(deleteOldCodes = true)
            val message = world.arrive(1, code(1), world.phone.now - 2 * DAY, isRead = true)
            val other = world.arrive(2, "Made-up line from the same sender.")
            world.before = {
                if (it == "bin") {
                    runBlocking { sync.decisions.moveTo(sync.handle(other), Category.PEOPLE, alsoFuture = true) }
                }
            }

            world.watched { world.removal.binOldCodes() }

            assertNull(sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `Undo of a take-out does not go back to before a correction of the clock`() =
        runBlocking<Unit> {
            world.confirmed()
            val message = world.arrive(1)
            world.phone.now -= 100 * DAY
            run()
            world.binned(message)
            val taken = sync.decisions.takeOutOfBin(listOf(sync.handle(message)))
            world.pass(HOUR)
            world.phone.now += 100 * DAY
            run()
            val corrected = world.phone.now

            sync.decisions.undo(checkNotNull(taken.undo))

            assertEquals(corrected, sync.noteAt(message.ref)?.binAt)
        }

    @Test
    fun `a step is forgotten once the clock is past where it came from`() =
        runBlocking<Unit> {
            world.confirmed()
            world.phone.now -= 3 * DAY
            run()
            world.pass(HOUR)
            world.phone.now += 4 * DAY

            run()

            assertNull(world.phoneStateNow().binStep)
        }
}
