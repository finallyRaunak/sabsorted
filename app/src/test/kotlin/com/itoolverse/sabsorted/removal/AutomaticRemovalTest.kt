package com.itoolverse.sabsorted.removal

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.OperationState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
    fun `the first start confirms the default and nothing else`() =
        runBlocking<Unit> {
            world.removal.atStart()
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
                world.removal.atStart()
                assertNull(world.phoneStateNow().confirmedBinLimit)
            }

            sync.phoneState.update { it.copy(userDataSetAsideAt = null) }
            world.settings.values.value =
                world.settings.values.value
                    .copy(binLimit = BinLimit.DAYS_7)
            world.removal.atStart()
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

            fun code(number: Int) = "48291$number is your OTP to sign in. Do not share it."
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
}
