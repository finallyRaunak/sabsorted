// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SMS_DATE = "CAST(ifnull(date,0) AS INTEGER)"
private const val MMS_DATE =
    "max(min(CAST(ifnull(date,0) AS INTEGER),9223372036854775),-9223372036854775)"

private data class Head(
    val kind: MessageKind,
    val dateMs: Long,
    val id: Long,
)

private fun sms(
    dateMs: Long,
    id: Long,
) = Head(MessageKind.SMS, dateMs, id)

private fun mms(
    dateMs: Long,
    id: Long,
) = Head(MessageKind.MMS, dateMs, id)

private fun at(
    dateMs: Long,
    id: Long,
) = StorePosition.At(dateMs, id)

class PageMergeTest {
    private fun merge(
        sms: List<Head>,
        mms: List<Head>,
        limit: Int,
        after: StorePosition = StorePosition(),
    ) = mergePage(sms, mms, after, limit) { at(it.dateMs, it.id) }

    @Test
    fun equalDatesGoByIdAndThenSmsFirst() {
        val page = merge(listOf(sms(3_000, 3), sms(3_000, 2)), listOf(mms(3_000, 3)), 10)

        assertEquals(listOf(sms(3_000, 3), mms(3_000, 3), sms(3_000, 2)), page.items)
        assertEquals(StorePosition(at(3_000, 2), at(3_000, 3)), page.next)
        assertTrue(page.isLast)
    }

    @Test
    fun aLimitOfOneNeitherSkipsNorRepeatsAcrossKinds() {
        val all = listOf(sms(3_000, 3), mms(3_000, 3), mms(3_000, 1), sms(2_000, 9), mms(1_000, 7))

        assertEquals(all, everyPage(all, 1))
        assertEquals(all, everyPage(all, 2))
    }

    @Test
    fun aKindThatGaveNothingKeepsItsPosition() {
        val before = StorePosition(sms = at(5_000, 5), mms = at(4_000, 4))

        val page = merge(listOf(sms(3_000, 3), sms(2_000, 2)), emptyList(), 1, before)

        assertEquals(listOf(sms(3_000, 3)), page.items)
        assertEquals(StorePosition(at(3_000, 3), at(4_000, 4)), page.next)
        assertTrue("one row is left", !page.isLast)
    }

    @Test
    fun aPageThatTakesAllIsTheLast() {
        assertTrue(merge(emptyList(), listOf(mms(2_000, 2), mms(1_000, 1)), 2).isLast)
        assertTrue(!merge(listOf(sms(3_000, 1)), listOf(mms(2_000, 2), mms(1_000, 1)), 2).isLast)
    }

    @Test
    fun twoEmptyKindsGiveAnEmptyLastPage() {
        val before = StorePosition(sms = at(5_000, 5))

        val page = merge(emptyList(), emptyList(), 500, before)

        assertTrue(page.items.isEmpty())
        assertEquals(before, page.next)
        assertTrue(page.isLast)
    }

    @Test
    fun rowsOutOfOrderAreSorted() {
        val page = merge(listOf(sms(1_000, 1), sms(2_000, 2)), emptyList(), 2)

        assertEquals(listOf(sms(2_000, 2), sms(1_000, 1)), page.items)
    }

    @Test
    fun theFirstPageHasNoSelection() {
        assertNull(afterSelection(MessageKind.SMS, null))
        assertNull(afterSelection(MessageKind.MMS, null))
    }

    @Test
    fun aFollowingPageStartsByDateThenId() {
        assertEquals("($SMS_DATE<5000 OR ($SMS_DATE=5000 AND _id<7))", afterSelection(MessageKind.SMS, at(5_000, 7)))
        assertEquals("($MMS_DATE<5 OR ($MMS_DATE=5 AND _id<7))", afterSelection(MessageKind.MMS, at(5_000, 7)))
    }

    @Test
    fun aPictureMessagePositionBetweenTwoSecondsTakesTheWholeEarlierSecond() {
        assertEquals("$MMS_DATE<=5", afterSelection(MessageKind.MMS, at(5_001, 7)))
        assertEquals("$MMS_DATE<=-6", afterSelection(MessageKind.MMS, at(-5_001, 7)))
    }

    @Test
    fun oneDateIsAskedForInTheUnitOfItsKind() {
        assertEquals("$SMS_DATE=5001", atSelection(MessageKind.SMS, 5_001))
        assertEquals("$MMS_DATE=5", atSelection(MessageKind.MMS, 5_000))
        assertNull(atSelection(MessageKind.MMS, 5_001))
    }

    @Test
    fun oneSecondIsAskedForInTheUnitOfItsKind() {
        assertEquals("$SMS_DATE>=5000 AND $SMS_DATE<=5999", secondSelection(MessageKind.SMS, 5_000))
        assertEquals("$MMS_DATE=5", secondSelection(MessageKind.MMS, 5_000))
    }

    private fun everyPage(
        all: List<Head>,
        limit: Int,
    ): List<Head> {
        var position = StorePosition()
        val read = mutableListOf<Head>()
        do {
            fun left(
                kind: MessageKind,
                after: StorePosition.At?,
            ) = all
                .filter { it.kind == kind }
                .filter { after == null || it.dateMs < after.dateMs || (it.dateMs == after.dateMs && it.id < after.id) }
                .take(limit + 1)
            val page = merge(left(MessageKind.SMS, position.sms), left(MessageKind.MMS, position.mms), limit, position)
            read += page.items
            position = page.next
        } while (!page.isLast && read.size <= all.size)
        return read
    }
}
