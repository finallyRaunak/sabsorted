// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private const val OK = RESULT_ACCEPTED
private const val NO_SERVICE = 4

class SendStateTest {
    private fun parts(
        vararg results: Int?,
        attempt: Int = 1,
        delivery: DeliveryResult = DeliveryResult.UNKNOWN,
    ) = results.mapIndexed { index, result -> PartResult(attempt, index + 1, result, delivery) }

    @Test
    fun `all parts accepted is sent, all failed is failed, a mix is unknown`() {
        assertEquals(SendState.SENT, stateOf(parts(OK, OK, OK), 1))
        assertEquals(SendState.FAILED, stateOf(parts(NO_SERVICE, 1), 1))
        assertEquals(SendState.UNKNOWN, stateOf(parts(OK, NO_SERVICE, OK), 1))
    }

    @Test
    fun `a missing result keeps the send waiting, and no parts at all is unknown`() {
        assertEquals(SendState.SENDING, stateOf(parts(OK, null, OK), 1))
        assertEquals(SendState.SENDING, stateOf(parts(NO_SERVICE, null), 1))
        assertEquals(SendState.UNKNOWN, stateOf(emptyList(), 1))
    }

    @Test
    fun `an older attempt that turns out sent wins over a later failure`() {
        val later = parts(NO_SERVICE, NO_SERVICE, attempt = 2)

        assertEquals(SendState.SENT, stateOf(parts(OK, OK) + later, 2))
    }

    @Test
    fun `a failed retry is not failed while an earlier attempt may have gone`() {
        val later = parts(NO_SERVICE, NO_SERVICE, attempt = 2)

        assertEquals(SendState.UNKNOWN, stateOf(parts(OK, null) + later, 2))
        assertEquals(SendState.UNKNOWN, stateOf(parts(OK, NO_SERVICE) + later, 2))
        assertEquals(SendState.UNKNOWN, stateOf(parts(null, null) + later, 2))
        // The older attempt's results came late, and every part of both was refused.
        assertEquals(SendState.FAILED, stateOf(parts(NO_SERVICE, NO_SERVICE) + later, 2))
    }

    @Test
    fun `parts of different attempts are never added together`() {
        val mixed = listOf(PartResult(1, 1, OK), PartResult(1, 2), PartResult(2, 1), PartResult(2, 2, OK))

        assertEquals(SendState.SENDING, stateOf(mixed, 2))
    }

    @Test
    fun `delivered needs a report for every part of one attempt`() {
        val delivered = DeliveryResult.DELIVERED
        val half = listOf(PartResult(1, 1, OK, delivered), PartResult(1, 2, OK))

        assertEquals(SendState.DELIVERED, stateOf(parts(OK, OK, delivery = delivered), 1))
        assertEquals(SendState.SENT, stateOf(half, 1))
        assertEquals(SendState.SENT, stateOf(parts(OK, delivery = DeliveryResult.NOT_DELIVERED), 1))
    }

    @Test
    fun `delivery statuses are read with Android's limits`() {
        assertEquals(DeliveryResult.DELIVERED, deliveryOf(0))
        assertEquals(DeliveryResult.DELIVERED, deliveryOf(31))
        assertEquals(DeliveryResult.PENDING, deliveryOf(32))
        assertEquals(DeliveryResult.PENDING, deliveryOf(63))
        assertEquals(DeliveryResult.NOT_DELIVERED, deliveryOf(64))
        assertEquals(DeliveryResult.NOT_DELIVERED, deliveryOf(127))
        assertEquals(DeliveryResult.UNKNOWN, deliveryOf(-1))
    }

    @Test
    fun `a CDMA status is read by its error class`() {
        assertEquals(DeliveryResult.DELIVERED, deliveryOf(0x00020000))
        assertEquals(DeliveryResult.PENDING, deliveryOf(0x02040000))
        assertEquals(DeliveryResult.NOT_DELIVERED, deliveryOf(0x03050000))
    }

    @Test
    fun `a final report is not replaced by still trying or by none`() {
        val start = DeliveryResult.UNKNOWN
        val pending = start.then(DeliveryResult.PENDING)

        assertEquals(DeliveryResult.PENDING, pending)
        assertEquals(DeliveryResult.NOT_DELIVERED, pending.then(DeliveryResult.NOT_DELIVERED))
        assertEquals(DeliveryResult.DELIVERED, DeliveryResult.DELIVERED.then(DeliveryResult.PENDING))
        assertEquals(DeliveryResult.DELIVERED, DeliveryResult.DELIVERED.then(DeliveryResult.NOT_DELIVERED))
        assertEquals(DeliveryResult.NOT_DELIVERED, DeliveryResult.NOT_DELIVERED.then(DeliveryResult.PENDING))
        assertEquals(DeliveryResult.PENDING, pending.then(DeliveryResult.UNKNOWN))
    }

    @Test
    fun `each result request has its own address of ids only`() {
        val addresses =
            listOf(7L, 8L).flatMap { send ->
                listOf(1, 2).flatMap { attempt ->
                    listOf(1, 2).flatMap { part -> ResultKind.entries.map { ResultAddress(send, attempt, part, it) } }
                }
            }

        val written = addresses.map { it.toString() }

        assertEquals(16, written.toSet().size)
        assertEquals(addresses, written.map(::parseResultAddress))
        assertEquals("sablab-send://result/7/1/2/SENT", ResultAddress(7, 1, 2, ResultKind.SENT).toString())
        assertNull(parseResultAddress("sablab-send://result/7/1/2/OTHER"))
        assertNull(parseResultAddress("sms:+915550000001"))
        assertNull(parseResultAddress(null))
    }
}
