// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    override fun string(column: String) = values.getValue(column).toString()

    override fun integer(column: String) = values.getValue(column) as Long

    override fun real(column: String) = values.getValue(column) as Double

    override fun blob(column: String) = values.getValue(column) as ByteArray
}

/**
 * A table of made-up rows. A query that asks for [unreadable] (row id to column) throws, or ends early when
 * [endsEarly] is set, as a row too big for a cursor window does.
 */
private class Table(
    private val ids: List<Long>,
    private val unreadable: Pair<Long, String>? = null,
    private val endsEarly: Boolean = false,
) : RowSource {
    var gone: Long? = null
    var failure: Exception = IllegalStateException("made up")
    var queries = 0

    override fun open(
        columns: Array<String>,
        selection: String?,
        order: String?,
    ): OpenRows {
        queries++
        val one = selection?.removePrefix("_id=")?.toLongOrNull()
        val found = ids.filter { (one == null || it == one) && !(one != null && it == gone) }
        return object : OpenRows {
            var at = -1

            override val count = found.size

            override val row: Row
                get() = CellRow(Values(mapOf("_id" to found[at], "body" to "made-up", "date" to found[at] * 10)))

            override fun next(): Boolean {
                val id = found.getOrNull(at + 1)
                val bad = id != null && unreadable?.first == id && unreadable.second in columns
                if (bad && !endsEarly) throw failure
                val moves = id != null && !bad
                if (moves) at++
                return moves
            }

            override fun close() = Unit
        }
    }
}

private fun RowSource.read(max: Int = 10) = rows(COLUMNS, null, null, max) { it.copied(COLUMNS) }

class RowReadsTest {
    @Test
    fun aRowThatCannotBeReadKeepsWhatCanBeAndStopsNoOther() {
        listOf(false, true).forEach { endsEarly ->
            val rows = Table(listOf(3, 2, 1), unreadable = 2L to "body", endsEarly = endsEarly).read()

            assertEquals(listOf(3L, 2L, 1L), rows.map { it.id })
            assertEquals(listOf(30L, 20L, 10L), rows.map { it.number("date") })
            assertNull(rows[1].text("body"))
            assertTrue("others whole", rows[0].text("body") == "made-up" && rows[2].text("body") == "made-up")
        }
    }

    @Test
    fun noMoreThanAskedForIsReadEvenRowByRow() {
        assertEquals(listOf(3L, 2L), Table(listOf(3, 2, 1)).read(2).map { it.id })
        assertEquals(listOf(3L, 2L), Table(listOf(3, 2, 1), unreadable = 3L to "body").read(2).map { it.id })
    }

    @Test
    fun aListThatEndsBeforeItsOwnCountIsAFailure() {
        val table = Table(listOf(3, 2, 1), unreadable = 2L to "_id", endsEarly = true)

        assertThrows(UnsteadyStoreException::class.java) { table.read() }
    }

    @Test
    fun aRowThatGoesWhileItIsReadFailsTheReadSoThatNothingIsTakenForTheLast() {
        val table = Table(listOf(3, 2, 1), unreadable = 2L to "body").apply { gone = 3 }

        assertThrows(UnsteadyStoreException::class.java) { table.read() }
    }

    @Test
    fun aCancellationIsNeverTriedAgain() {
        val table = Table(listOf(1), unreadable = 1L to "body").apply { failure = CancellationException() }

        assertThrows(CancellationException::class.java) { table.read() }
        assertEquals(1, table.queries)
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
