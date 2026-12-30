package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.messaging.receive.DerivedCodeRows
import com.itoolverse.sabsorted.messaging.receive.DerivedSpam
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val CODE = "123456 is your OTP for login. Do not share it."
private const val AT = 2_000_000_000_000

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
    ) = codes.unalerted(since, above, above).map { it.id }

    @Test
    fun `an arrival and a rebuild are told of, an import is not`() =
        runBlocking<Unit> {
            val first = code(1)
            world.arrive(first)
            assertEquals(listOf(first.ref), world.sortedRefs)

            world.write(first.ref, origin = Origin.REBUILD)
            assertEquals(listOf(first.ref, first.ref), world.sortedRefs)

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

            assertEquals(setOf(junk.ref), DerivedSpam(world.databases).among(listOf(junk.ref, other.ref)))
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
}
