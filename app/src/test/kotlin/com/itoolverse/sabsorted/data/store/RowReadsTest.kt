// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

private val COLUMNS = arrayOf("_id", "body", "date")

private class Values(
    private val values: Map<String, Any?>,
) : Cells {
    override fun type(column: String) =
        when (values[column]) {
            null -> CellType.NULL
            is Long -> CellType.INTEGER
            is Double -> CellType.REAL
            is ByteArray -> CellType.BLOB
            else -> CellType.TEXT
        }

    override fun string(column: String) = values[column]?.toString()

    override fun integer(column: String) = values.getValue(column) as Long

    override fun real(column: String) = values.getValue(column) as Double

    override fun blob(column: String) = values.getValue(column) as ByteArray
}

/** What one query of the made-up table meets: an error thrown, or with [ENDS_EARLY] a cursor that stops short. */
private val ENDS_EARLY = RuntimeException("ends early")

/** A table of made-up rows. [fault] is asked of every row of every query: the columns, the row and how often. */
private class Table(
    private val ids: List<Long>,
    private val fault: (columns: List<String>, id: Long, time: Int) -> Throwable? = { _, _, _ -> null },
) : RowSource {
    var gone: Long? = null
    val asked = mutableListOf<List<String>>()
    private val times = mutableMapOf<Pair<List<String>, Long>, Int>()

    override fun open(
        columns: Array<String>,
        selection: String?,
        order: String?,
    ): OpenRows {
        asked += columns.toList()
        val one = selection?.removePrefix("_id=")?.toLongOrNull()
        val found = ids.filter { (one == null || it == one) && !(one != null && it == gone) }
        return object : OpenRows {
            var at = -1

            override val count = found.size

            override val row: Row
                get() = CellRow(Values(mapOf("_id" to found[at], "body" to "made-up", "date" to found[at] * 10)))

            override fun next(): Boolean {
                val id = found.getOrNull(at + 1)
                val met = id?.let { fault(columns.toList(), it, times.merge(columns.toList() to it, 1, Int::plus)!!) }
                if (met != null && met !== ENDS_EARLY) throw met
                val moves = id != null && met == null
                if (moves) at++
                return moves
            }

            override fun close() = Unit
        }
    }
}

/** Row 2 meets [error] whenever [column] is asked for, at the times [at] says. */
private fun bad(
    column: String,
    error: (time: Int) -> Throwable?,
) = Table(listOf(3, 2, 1), { columns, id, time -> if (id == 2L && column in columns) error(time) else null })

private fun tooBig() = UnreadableValueException("made-up size")

private fun RowSource.read(max: Int = 10) = rows(COLUMNS, null, null, max) { it.copied(COLUMNS) }

private fun List<Row>.values() = map { Triple(it.number("_id"), it.text("body"), it.number("date")) }

private val WHOLE = listOf(3L, 2L, 1L).map { Triple(it, "made-up", it * 10) }

class RowReadsTest {
    @Test
    fun aReadThatFailsOnceGivesEveryRowWhole() {
        listOf(IllegalStateException("made up"), NoCursorException(), ENDS_EARLY, tooBig()).forEach { error ->
            var failed = false
            val table = Table(listOf(3, 2, 1), { _, _, _ -> error.takeUnless { failed }.also { failed = true } })

            assertEquals(WHOLE, table.read().values())
        }
    }

    @Test
    fun aRowThatKeepsFailingWithAnErrorOfTheStoreFailsTheWholeRead() {
        val error = IllegalArgumentException("made up")

        assertThrows(IllegalArgumentException::class.java) { bad("body") { error }.read() }
        assertThrows(UnsteadyStoreException::class.java) { bad("body") { ENDS_EARLY }.read() }
    }

    @Test
    fun aValueThatCannotBeReadTwiceIsLeftOutTheSameWayEveryTime() {
        val table = bad("body") { tooBig() }

        val first = table.read().values()
        val second = table.read().values()

        assertEquals(listOf(WHOLE[0], Triple(2L, null, 20L), WHOLE[2]), first)
        assertEquals(first, second)
    }

    @Test
    fun aValueIsGivenUpOnlyAfterAPlainReadOfTheStoreSucceededInBetween() {
        val table = bad("body") { tooBig() }

        table.read()

        val alone = table.asked.indexOf(listOf("body"))
        assertEquals(listOf(listOf("body"), listOf("_id"), listOf("body")), table.asked.subList(alone, alone + 3))
    }

    @Test
    fun aValueThatCanBeReadTheSecondTimeIsKept() {
        // Row by row the whole row fails too, then the column once.
        val table =
            Table(listOf(3, 2, 1), { columns, id, time ->
                tooBig().takeIf { id == 2L && "body" in columns && (columns.size > 1 || time == 1) }
            })

        assertEquals(WHOLE, table.read().values())
    }

    @Test
    fun anotherErrorTheSecondTimeFailsTheWholeRead() {
        listOf(NoCursorException(), UnreadableValueException("another made-up error")).forEach { other ->
            val table =
                Table(listOf(3, 2, 1), { columns, id, time ->
                    when {
                        id != 2L || "body" !in columns -> null
                        columns.size == 1 && time == 2 -> other
                        else -> tooBig()
                    }
                })

            assertThrows(other.javaClass) { table.read() }
        }
    }

    @Test
    fun noCursorInTheRetryFailsTheWholeRead() {
        val table = bad("body") { time -> if (time == 1) tooBig() else NoCursorException() }

        assertThrows(NoCursorException::class.java) { table.read() }
    }

    @Test
    fun theIdAndTheDateAreNeverGivenUp() {
        listOf("_id", "date").forEach { column ->
            assertThrows(UnreadableValueException::class.java) { bad(column) { tooBig() }.read() }
        }
    }

    @Test
    fun noMoreThanAskedForIsReadEvenRowByRow() {
        assertEquals(listOf(3L, 2L), Table(listOf(3, 2, 1)).read(2).map { it.id })
        assertEquals(listOf(3L, 2L), bad("body") { tooBig() }.read(2).map { it.id })
    }

    @Test
    fun aRowThatGoesWhileItIsReadFailsTheReadSoThatNothingIsTakenForTheLast() {
        val table = bad("body") { tooBig() }.apply { gone = 3 }

        assertThrows(UnsteadyStoreException::class.java) { table.read() }
    }

    @Test
    fun aCancellationIsNeverTriedAgain() {
        val table = bad("body") { CancellationException() }

        assertThrows(CancellationException::class.java) { table.read() }
        assertEquals(1, table.asked.size)
    }

    @Test
    fun onlyAStoreMessageAboutSizeSaysThatARowIsTooBig() {
        assertTrue(saysTooBig("Row too big to fit into CursorWindow requiredPos=0, totalRows=1"))
        assertTrue(saysTooBig("string or blob too big (code 18 SQLITE_TOOBIG)"))
        listOf(null, "", "database is locked (code 5 SQLITE_BUSY)").forEach { assertTrue(!saysTooBig(it)) }
    }

    /**
     * Android 8 gives no error and no early end for a row too big for the window: every field says it is
     * NULL, and only getting its string throws, where [throwing] is set.
     */
    private class Window(
        private val unfit: (columns: List<String>, id: Long, time: Int) -> Boolean,
        private val throwing: Boolean,
    ) : RowSource {
        private var time = 0

        override fun open(
            columns: Array<String>,
            selection: String?,
            order: String?,
        ): OpenRows {
            val one = selection?.removePrefix("_id=")?.toLongOrNull()
            val found = listOf(3L, 2L, 1L).filter { one == null || it == one }
            time++
            return object : OpenRows {
                var at = -1

                override val count = found.size

                override val row: Row
                    get() {
                        val id = found[at]
                        val whole = Values(mapOf("_id" to id, "body" to "made-up", "date" to id * 10))
                        return CellRow(if (unfit(columns.toList(), id, time)) Missing(throwing) else whole)
                    }

                override fun next() = (at + 1 < found.size).also { if (it) at++ }

                override fun close() = Unit
            }
        }
    }

    private class Missing(
        private val throwing: Boolean,
    ) : Cells {
        override fun type(column: String) = CellType.NULL

        override fun string(column: String): String? = if (throwing) throw tooBig() else null

        override fun integer(column: String) = error("made up")

        override fun real(column: String) = error("made up")

        override fun blob(column: String) = error("made up")
    }

    @Test
    fun aFieldThatSaysNullButIsNotThereIsNotTakenForNull() {
        // The body fits in no window; the other columns fit when the body is not asked for with them.
        val rows = Window({ columns, id, _ -> id == 2L && "body" in columns }, throwing = true).read()

        assertEquals(listOf(WHOLE[0], Triple(2L, null, 20L), WHOLE[2]), rows.values())
    }

    @Test
    fun aRowWithoutAnIdIsNeverGivenAsARow() {
        val always = Window({ _, id, _ -> id == 2L }, throwing = false)
        val once = Window({ _, id, time -> id == 2L && time == 1 }, throwing = false)

        assertThrows(UnsteadyStoreException::class.java) { always.read() }
        assertEquals(WHOLE, once.read().values())
    }

    @Test
    fun aRowWithAnIdBelowOneIsStillARow() {
        listOf(0L, -4L).forEach { id -> assertEquals(2, Table(listOf(3, id)).read().size) }
    }

    @Test
    fun aRowThatWasNotAskedForIsNotGiven() {
        val table = Table(listOf(3, 2, 1))

        fun read(vararg ids: Long) = table.rows(COLUMNS, null, null, 10, onlyOf(ids.toSet()) { it.copied(COLUMNS) })

        assertThrows(UnsteadyStoreException::class.java) { read(3, 2) }
        assertEquals(WHOLE, read(1, 2, 3).values())
    }

    @Test
    fun aStubOfEitherKindCarriesTheThreadOfItsMessage() {
        val row = CellRow(Values(mapOf("_id" to 1L, "date" to 1L, "thread_id" to 7L)))

        listOf(SMS_STUB_COLUMNS to ::smsStub, MMS_STUB_COLUMNS to ::mmsStub).forEach { (columns, stub) ->
            assertEquals(7L, stub(row.copied(columns)).threadId)
        }
    }

    private fun number(value: Any?) = CellRow(Values(mapOf("c" to value))).copied(arrayOf("c")).number("c")

    @Test
    fun aNumberIsTheWholeNumberSqliteWouldMakeOfTheValue() {
        val values = listOf(null, 5L, 1.9, -1.9, "", "null", "123", "0123", "0x1A", " 9x", "-4", "1e3")

        assertEquals(listOf(null, 5L, 1L, -1L, 0L, 0L, 123L, 123L, 0L, 9L, -4L, 1L), values.map(::number))
        assertEquals(34L, number("34".toByteArray()))
        assertEquals(Long.MAX_VALUE, number("99999999999999999999"))
        assertEquals(Long.MIN_VALUE, number("-99999999999999999999"))
    }

    @Test
    fun bytesInATextColumnAreReadAsUtf8() {
        val row = CellRow(Values(mapOf("body" to "बनावटी".toByteArray())))

        assertTrue("text", row.text("body") == "बनावटी")
    }
}
