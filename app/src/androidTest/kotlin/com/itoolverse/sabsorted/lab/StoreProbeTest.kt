// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import android.app.Instrumentation
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony
import android.provider.Telephony.Mms
import android.provider.Telephony.Sms
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.lab.receive.AndroidSmsStore
import com.itoolverse.sabsorted.lab.receive.StoreProbes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val SENDER = "AX-DEMOCO-S"
private const val NUMBER = "+915550000009"
private const val LONG_LENGTH = 4_000

// The runner takes this code for news of a test that is still running.
private const val STILL_RUNNING = 2

/**
 * What Android's message store does, on each Android version. A fact the data model promises is
 * asserted; any other is only printed, as a line "LAB name=number" of `am instrument`.
 * Every test removes the rows it added, and no other row.
 */
@RunWith(AndroidJUnit4::class)
class StoreProbeTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val probes by lazy { StoreProbes(context) }
    private val added = mutableListOf<Uri>()

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasAdded() {
        added.forEach { probes.delete(it) }
    }

    @Test
    fun seenIsKeptAsWritten() {
        val unseen = sms("Made-up probe: not seen", seen = false)
        val seen = sms("Made-up probe: seen", seen = true)

        assertEquals(0, probes.sms(unseen)?.seen)
        assertEquals(1, probes.sms(seen)?.seen)
        assertTrue(AndroidSmsStore(context).markSeen(unseen))
        assertEquals(1, probes.sms(unseen)?.seen)
    }

    @Test
    fun unseenIsSetBackOnlyOnTheUnreadInboxRowOfThatTime() {
        val store = AndroidSmsStore(context)
        val date = now()
        val unread = sms("Made-up probe: unread", date = date, read = false)
        val read = sms("Made-up probe: read", date = date + 1)
        val sent = sentSms(date + 2)

        store.markUnseen(unread, date + 3)
        store.markUnseen(read, date + 1)
        store.markUnseen(sent, date + 2)
        store.markUnseenArrived(date + 1)
        store.markUnseenArrived(date + 2)

        listOf(unread, read, sent).forEach { assertEquals(1, probes.sms(it)?.seen) }
        store.markUnseen(unread, date)
        assertEquals(0, probes.sms(unread)?.seen)
        store.markSeen(unread)
        store.markUnseenArrived(date)
        assertEquals(0, probes.sms(unread)?.seen)
    }

    private fun sentSms(date: Long): Long {
        val values =
            ContentValues().apply {
                put(Sms.ADDRESS, NUMBER)
                put(Sms.BODY, "Made-up probe: sent")
                put(Sms.DATE, date)
                put(Sms.SEEN, 1)
                put(Sms.READ, 0)
            }
        val id = insertedId(context.contentResolver.insert(Sms.Sent.CONTENT_URI, values))
        assertTrue("The store refused a row", id > 0)
        added += ContentUris.withAppendedId(Sms.CONTENT_URI, id)
        return id
    }

    @Test
    fun wrongGuardRemovesNoSms() {
        val body = "Made-up probe: guarded delete"
        val date = now()
        val id = sms(body, date = date)
        val guard = "${Sms._ID}=? AND ${Sms.DATE}=? AND ${Sms.ADDRESS}=? AND ${Sms.BODY}=?"
        val right = listOf("$id", "$date", SENDER, body)
        val wrong = listOf(1 to "${date + 1}", 2 to NUMBER, 3 to "$body.")

        wrong.forEach { (position, value) ->
            val values = right.toMutableList().also { it[position] = value }
            assertEquals(0, probes.delete(Sms.CONTENT_URI, guard, values))
        }
        assertTrue(probes.smsExists(id))
        // The same guard with the right values does remove, so the zeros above mean something.
        assertEquals(1, probes.delete(Sms.CONTENT_URI, guard, right))
    }

    @Test
    fun wrongGuardRemovesNoPictureMessage() {
        val date = now() / 1_000
        val id = notice(date)
        val guard = "${Mms._ID}=? AND ${Mms.DATE}=? AND ${Mms.CONTENT_LOCATION}=? AND ${Mms.SUBJECT}=?"
        val right = listOf("$id", "$date", location(date), subject(date))
        val wrong = listOf(1 to "${date + 1}", 2 to location(date + 1), 3 to subject(date + 1))

        wrong.forEach { (position, value) ->
            val values = right.toMutableList().also { it[position] = value }
            assertEquals(0, probes.delete(Mms.CONTENT_URI, guard, values))
        }
        // The sender of a picture message is in another table. Whether a guard can name it at all:
        val byAddress =
            runCatching { probes.delete(Mms.CONTENT_URI, "${Mms._ID}=? AND address=?", listOf("$id", NUMBER)) }
        lab("mms_address_guard_accepted", byAddress.isSuccess)
        assertTrue(probes.noticeExists(id))
        assertEquals(1, probes.delete(Mms.CONTENT_URI, guard, right))
    }

    @Test
    fun itemAddressOfAnSms() {
        val id = sms("Made-up probe: delete by item address")
        val item = ContentUris.withAppendedId(Sms.CONTENT_URI, id)

        val removed = runCatching { probes.delete(item, "${Sms.DATE}=?", listOf("1")) }

        lab("sms_item_delete_threw", removed.isFailure)
        lab("sms_item_delete_ignores_selection", !probes.smsExists(id))
    }

    @Test
    fun itemAddressOfAPictureMessage() {
        val id = notice(now() / 1_000)
        val item = ContentUris.withAppendedId(Mms.CONTENT_URI, id)

        val removed = runCatching { probes.delete(item, "${Mms.DATE}=?", listOf("1")) }

        lab("mms_item_delete_threw", removed.isFailure)
        lab("mms_item_delete_ignores_selection", !probes.noticeExists(id))
    }

    @Test
    @WithoutSmsRole
    fun insertWithoutRoleWritesNothing() {
        assumeFalse("The app is the SMS app", LabRole(context).isHeld())
        val date = now()
        val body = "Made-up probe: without the role $date"

        val answer = runCatching { probes.insertSmsAnswer(SENDER, body, date, date, seen = true) }
        val rows = probes.smsWithBody(body)

        lab("insert_without_role_threw", answer.isFailure)
        lab("insert_without_role_answered_an_address", answer.getOrNull() != null)
        lab("insert_without_role_id", insertedId(answer.getOrNull()))
        lab("insert_without_role_rows", rows.toLong())
        if (rows > 0) removeAsSmsApp(insertedId(answer.getOrNull()))
        assertEquals(0L, insertedId(answer.getOrNull()))
        assertEquals(0, rows)
    }

    @Test
    fun idAfterDeletingTheHighest() {
        val first = sms("Made-up probe: highest id")
        val wasHighest = probes.highestSmsId() == first
        probes.delete(ContentUris.withAppendedId(Sms.CONTENT_URI, first))

        val second = sms("Made-up probe: after the highest")

        lab("first_was_highest", wasHighest)
        lab("id_reused", first == second)
    }

    @Test
    fun textAddressAndTimeAreReadBackEqual() {
        val long = "Made-up long text. ".repeat(LONG_LENGTH).take(LONG_LENGTH)
        val texts = listOf("यह एक बनावटी परीक्षण संदेश है।", "Made-up 😀👨‍👩‍👧 test 🇮🇳", long)

        texts.forEachIndexed { index, body ->
            val date = now() + index
            val address = if (index == 0) NUMBER else SENDER
            val read = probes.sms(sms(body, date = date, address = address, dateSent = date - 1))

            // Not assertEquals on the text: its failure message would quote it.
            assertTrue("text $index", read?.body == body)
            assertTrue("address $index", read?.address == address)
            assertEquals(date, read?.date)
            assertEquals(date - 1, read?.dateSent)
        }
        lab("texts_read_back", texts.size.toLong())
    }

    @Suppress("LongParameterList")
    private fun sms(
        body: String,
        seen: Boolean = true,
        date: Long = now(),
        address: String = SENDER,
        dateSent: Long = date,
        read: Boolean = true,
    ): Long {
        val id = insertedId(probes.insertSmsAnswer(address, body, date, dateSent, seen, read))
        assertTrue("The store refused a row", id > 0)
        added += ContentUris.withAppendedId(Sms.CONTENT_URI, id)
        return id
    }

    private fun notice(date: Long): Long {
        val id = probes.insertNotice(date, subject(date), "lab$date", location(date))
        assertTrue("The store refused a notice", id > 0)
        added += ContentUris.withAppendedId(Mms.CONTENT_URI, id)
        return id
    }

    private fun subject(date: Long) = "Made-up subject $date"

    private fun location(date: Long) = "http://example.invalid/$date"

    /** Only for a row that should not exist: without the role it cannot be removed. */
    private fun removeAsSmsApp(id: Long) {
        if (id <= 0) return
        val previous = Telephony.Sms.getDefaultSmsPackage(context)
        takeSmsRole(context)
        try {
            probes.delete(ContentUris.withAppendedId(Sms.CONTENT_URI, id))
        } finally {
            giveSmsRoleBack(context, previous)
        }
    }

    private fun now() = System.currentTimeMillis()

    private fun lab(
        name: String,
        value: Boolean,
    ) = lab(name, if (value) 1L else 0L)

    private fun lab(
        name: String,
        value: Long,
    ) {
        val line = Bundle().apply { putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nLAB $name=$value\n") }
        InstrumentationRegistry.getInstrumentation().sendStatus(STILL_RUNNING, line)
    }
}
