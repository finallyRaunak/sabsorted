package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.receive.DerivedCodeRows
import com.itoolverse.sabsorted.messaging.receive.DerivedMarks
import com.itoolverse.sabsorted.messaging.receive.SortedAs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val CODE = "123456 is your OTP for login. Do not share it."
private const val AT = 2_000_000_000_000
private const val SCAM = "Your account is blocked. https://kyc-desk.example/form"
private const val DAY = 86_400_000L

/** What the writer tells of, and `code_alerted`. */
class SortedRowsTest {
    @get:Rule
    val world = SyncWorld()

    private val codes by lazy { DerivedCodeRows(world.databases) }

    private fun code(
        id: Long,
        isRead: Boolean = false,
        box: MessageBox = MessageBox.INBOX,
        dateMs: Long = AT + id,
    ) = storedSms(id = id, body = CODE, dateMs = dateMs, box = box, isRead = isRead)

    private suspend fun unalerted(
        since: Long = AT,
        above: Long = Long.MAX_VALUE,
    ) = codes.unalerted(since, above, above).map { it.ref.id }

    @Test
    fun `an arrival and a rebuild are told of, an import is not`() =
        runBlocking<Unit> {
            val first = code(1)
            world.arrive(first)
            assertEquals(listOf(first.ref), world.sortedRefs)

            world.write(first.ref, origin = Origin.REBUILD)
            assertEquals(listOf(first.ref, first.ref), world.sortedRefs)
            assertEquals(listOf(first.ref), world.rebuiltRefs)

            val old = code(2)
            world.store.add(old)
            world.write(old.ref, origin = Origin.IMPORT)
            assertEquals(2, world.sortedRefs.size)
        }

    @Test
    fun `an import writes its rows as alerted, an arrival does not`() =
        runBlocking<Unit> {
            val old = code(1)
            world.store.add(old)
            world.write(old.ref, origin = Origin.IMPORT)
            world.arrive(code(2))

            assertEquals(true, world.rowOf(old.ref).codeAlerted)
            assertEquals(listOf(2L), unalerted())
        }

    @Test
    fun `an import of a row that is there keeps what it has`() =
        runBlocking<Unit> {
            val first = code(1)
            world.arrive(first)
            world.write(first.ref, origin = Origin.IMPORT)

            assertEquals(false, world.rowOf(first.ref).codeAlerted)
        }

    @Test
    fun `only unread incoming codes, listed since then or above the ids, are asked for`() =
        runBlocking<Unit> {
            world.arrive(code(1, dateMs = AT - 10))
            world.arrive(code(2, isRead = true))
            world.arrive(code(3, box = MessageBox.SENT))
            world.arrive(code(4))
            world.arrive(storedSms(id = 5, body = "A made-up line.", dateMs = AT + 5))

            assertEquals(listOf(4L), unalerted())
            assertEquals(listOf(1L, 4L), unalerted(above = 0))
        }

    @Test
    fun `those sorted into spam are told apart`() =
        runBlocking<Unit> {
            val junk = code(1)
            val other = code(2)
            world.arrive(junk, other)
            val row = world.rowOf(junk.ref)
            world.derived.dao().updatePlacement(row.rowId, row.category, row.reason, MessagePlace.SPAM, "")

            val says = DerivedMarks(world.databases).of(mapOf(junk.ref to junk.dateMs, other.ref to other.dateMs))

            assertEquals(listOf(junk.ref), says.filterValues { it.isSpam }.keys.toList())
        }

    @Test
    fun `a row of another date says nothing of this message`() =
        runBlocking<Unit> {
            val old = code(1)
            world.arrive(old)

            val says = DerivedMarks(world.databases).of(mapOf(old.ref to old.dateMs + 1))

            assertEquals(emptyMap<MessageRef, SortedAs>(), says)
        }

    @Test
    fun `a code, a possible scam and a word rule are each told`() =
        runBlocking<Unit> {
            world.seed()
            val info = checkNotNull(world.user.dao().info())
            world.user.dao().putInfo(info.copy(lastChange = info.lastChange + 1))
            val rule = SpamRuleRow(0, SpamRuleType.WORDS, "offer", world.phone.now, null, info.lastChange + 1)
            world.user.dao().upsertSpamRule(rule)
            val code = code(1)
            val scam = storedSms(id = 2, body = SCAM, dateMs = AT + 2)
            val caught = storedSms(id = 3, body = "A made-up offer line.", dateMs = AT + 3)
            val plain = storedSms(id = 4, body = "A made-up line.", dateMs = AT + 4)
            world.arrive(code, scam, caught, plain)

            val says =
                DerivedMarks(world.databases).of(
                    listOf(code, scam, caught, plain).associate {
                        it.ref to
                            it.dateMs
                    },
                )

            assertEquals(true, says[code.ref]?.isCode)
            assertEquals(AlertMark.POSSIBLE_SCAM, says[scam.ref]?.mark)
            assertEquals(AlertMark.MOVED_TO_SPAM, says[caught.ref]?.mark)
            assertEquals(AlertMark.NONE, says[plain.ref]?.mark)
        }

    @Test
    fun `alerted is set on the message of that date alone`() =
        runBlocking<Unit> {
            val first = code(1)
            world.arrive(first)

            codes.setAlerted(first.ref, first.dateMs + 1)
            assertEquals(listOf(1L), unalerted())
            codes.setAlerted(first.ref, first.dateMs)
            assertEquals(emptyList<Long>(), unalerted())
        }

    @Test
    fun `sync writes as alerted every code that can no longer be owed its sound`() =
        runBlocking<Unit> {
            world.ringClock = AT
            world.floorMs = AT - 100
            val recent = code(1, dateMs = AT - 50)
            val old = code(2, dateMs = AT - DAY - 50)
            val read = code(3, isRead = true, dateMs = AT - 50)
            val early = code(4, dateMs = AT - 200)
            val theirs = code(5, dateMs = AT - 50)
            val sent = code(6, box = MessageBox.SENT, dateMs = AT - 50)
            world.others.add(theirs.ref)

            world.arrive(recent, old, read, early, theirs, sent)

            val written = listOf(recent, old, read, early, theirs, sent).map { world.rowOf(it.ref).codeAlerted }
            assertEquals(listOf(false, true, true, true, true, true), written)
        }
}
