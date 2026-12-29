// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser

import com.itoolverse.sabsorted.parser.fixtures.corpus.PracticeSet
import com.itoolverse.sabsorted.parser.sorting.ARRIVAL
import com.itoolverse.sabsorted.parser.sorting.LIST
import com.itoolverse.sabsorted.parser.sorting.LISTED
import com.itoolverse.sabsorted.parser.sorting.PHONE
import com.itoolverse.sabsorted.parser.sorting.PROMO
import com.itoolverse.sabsorted.parser.sorting.SERVICE
import com.itoolverse.sabsorted.parser.sorting.ZONE
import com.itoolverse.sabsorted.parser.sorting.sorter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class QuickCheckTest {
    private fun channel(
        sender: String?,
        body: String,
        covered: Boolean = false,
    ) = sorter.quickCheck(sender, body, ARRIVAL, ZONE, covered).channel

    @Test
    fun `the first channel that fits wins`() {
        assertEquals(AlertChannel.CODES, channel(PROMO, "482915 is your OTP.", covered = true))
        assertEquals(AlertChannel.CODES, channel(PHONE, "OTP for order 4821.", covered = true))
        assertEquals(AlertChannel.SPAM, channel(PROMO, "Sale today.", covered = true))
        assertEquals(AlertChannel.OFFERS, channel(PROMO, "Sale today."))
        assertEquals(AlertChannel.OTHER, channel(PROMO, "Rs 500 debited from a/c XX4821."))
        assertEquals(AlertChannel.PEOPLE, channel(PHONE, "Hello."))
        assertEquals(AlertChannel.MONEY, channel(LISTED, "Your statement is ready."))
        assertEquals(AlertChannel.OTHER, channel(SERVICE, "Your statement is ready."))
        assertEquals(AlertChannel.OTHER, channel(null, ""))
    }

    @Test
    fun `a shop in the list uses the orders channel`() {
        val shop =
            com.itoolverse.sabsorted.parser.brand.BrandDirectory(
                listOf(
                    com.itoolverse.sabsorted.parser.brand
                        .Brand("kartly", "Kartly", emptyList()),
                ),
                listOf(
                    com.itoolverse.sabsorted.parser.brand
                        .SenderCode("KARTLY", "kartly", Category.ORDERS, "x"),
                ),
            )
        val quick = MessageSorter(shop).quickCheck("AX-KARTLY-S", "Hello.", ARRIVAL, ZONE)
        assertEquals(AlertChannel.ORDERS, quick.channel)
    }

    // The bundled list may already be loaded by another test, so only an untouched sorter's answer is known
    // to be one of these two.
    @Test
    fun `the quick check works without the list`() {
        val channel = MessageSorter().quickCheck("AX-HDFCBK-S", "Hello.", ARRIVAL, ZONE).channel
        assertTrue(channel == AlertChannel.OTHER || channel == AlertChannel.MONEY)
    }

    @Test
    fun `a failure gives no codes and the channel of the sender`() {
        val failed = sorter.quickCheck(PHONE, "482915 is your OTP.", Instant.MAX, ZONE)
        assertTrue(failed.failed)
        assertTrue(failed.codes.codes.isEmpty())
        assertEquals(AlertChannel.PEOPLE, failed.channel)
    }

    @Test
    fun `the quick check and full sorting find the same codes`() {
        val differing =
            PracticeSet.all.filterNot { message ->
                val received = Instant.ofEpochMilli(message.sms.receivedAtMillis)
                val quick = sorter.quickCheck(message.sms.sender, message.sms.body, received, ZONE)
                val full = sorter.sort(IncomingMessage(message.sms.sender, message.sms.body, received, ZONE))
                quick.codes.codes.map {
                    it.value to it.expiresAt
                } == full.codes.codes.map { it.value to it.expiresAt } &&
                    quick.codes.isProtected == full.codes.isProtected
            }
        assertEquals(emptyList<String>(), differing.map { it.id })
    }
}
