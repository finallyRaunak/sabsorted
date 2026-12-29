// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

private const val ADDRESS = "+915550000001"
private const val HINDI = "यह एक बनावटी विषय है"

private class MapRow(
    private vararg val values: Pair<String, Any?>,
) : Row {
    private val map = values.toMap()

    override fun text(column: String) = map[column]?.toString()

    override fun number(column: String) = (map[column] as Number?)?.toLong()
}

private fun sha(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun asStored(text: String) = String(text.toByteArray(), Charsets.ISO_8859_1)

class RowReadingTest {
    private fun smsRow(vararg changed: Pair<String, Any?>): Row {
        val row =
            mapOf<String, Any?>(
                "_id" to 7,
                "thread_id" to 3,
                "address" to ADDRESS,
                "body" to "Made-up message.",
                "date" to 5_000,
                "date_sent" to 4_000,
                "type" to 1,
                "read" to 1,
                "sub_id" to 2,
            ) + changed
        return MapRow(*row.toList().toTypedArray())
    }

    @Test
    fun aReceivedSmsNamesItsSender() {
        val message = smsMessage(smsRow())

        assertEquals(MessageRef(MessageKind.SMS, 7), message.ref)
        assertEquals(MessageBox.INBOX, message.box)
        assertEquals(PartyRole.FROM, message.parties.single().role)
        assertTrue("sender", message.sender == ADDRESS)
        assertTrue("body", message.body == "Made-up message.")
        assertEquals(listOf(5_000L, 4_000L, 3L), listOf(message.dateMs, message.dateSentMs, message.threadId))
        assertEquals(2, message.subId)
        assertTrue(message.isRead)
    }

    @Test
    fun aSentSmsNamesItsRecipient() {
        assertEquals(PartyRole.TO, smsMessage(smsRow("type" to 2)).parties.single().role)
    }

    @Test
    fun everyBoxNumberHasABoxAndAnUnknownOneCountsAsReceived() {
        val boxes = (0..7).map { smsMessage(smsRow("type" to it)).box }

        assertEquals(
            listOf(
                MessageBox.UNKNOWN,
                MessageBox.INBOX,
                MessageBox.SENT,
                MessageBox.DRAFT,
                MessageBox.OUTBOX,
                MessageBox.FAILED,
                MessageBox.QUEUED,
                MessageBox.UNKNOWN,
            ),
            boxes,
        )
        assertEquals(PartyRole.FROM, smsMessage(smsRow("type" to null)).parties.single().role)
    }

    @Test
    fun noAddressAndAnEmptyAddressStayApart() {
        assertTrue(smsMessage(smsRow("address" to null)).parties.isEmpty())
        assertTrue("empty", smsMessage(smsRow("address" to "")).sender == "")
    }

    @Test
    fun missingValuesAreNullAndNeverZero() {
        val message =
            smsMessage(
                smsRow(
                    "body" to null,
                    "date" to null,
                    "date_sent" to 0,
                    "sub_id" to -1,
                    "thread_id" to null,
                    "read" to null,
                ),
            )

        assertTrue("body", message.body == "")
        assertEquals(0L, message.dateMs)
        assertNull(message.dateSentMs)
        assertNull(message.subId)
        assertNull(message.threadId)
        assertTrue(!message.isRead)
    }

    @Test
    fun theLightColumnsAgreeWithTheWholeMessage() {
        val stub = smsStub(smsRow("type" to 5, "read" to 0))

        assertEquals(MessageRef(MessageKind.SMS, 7), stub.ref)
        assertEquals(MessageBox.FAILED, stub.box)
        assertEquals(5_000L, stub.dateMs)
        assertTrue(!stub.isRead)
    }

    private fun mmsRow(vararg changed: Pair<String, Any?>): Row {
        val row =
            mapOf<String, Any?>(
                "_id" to 9,
                "date" to 5,
                "date_sent" to 0,
                "msg_box" to 1,
                "read" to 0,
                "sub_id" to 1,
                "thread_id" to 3,
                "m_type" to 132,
                "sub" to null,
                "sub_cs" to null,
                "tr_id" to "made-up-transaction",
                "ct_l" to "http://mms.example/1",
                "m_size" to 300,
            ) + changed
        return MapRow(*row.toList().toTypedArray())
    }

    @Test
    fun aPictureMessageDateIsInWholeSecondsAndItsTextPartsAreTheBody() {
        val parts =
            storedParts(
                listOf(
                    PartRow(3, 2, "text/plain", " two"),
                    PartRow(2, 1, "Text/Plain; charset=utf-8", "one"),
                    PartRow(1, 0, "application/smil", "<smil/>"),
                ),
            ) { null }

        val message = mmsMessage(mmsRow("date_sent" to 4), emptyList(), parts)

        assertEquals(MessageRef(MessageKind.MMS, 9), message.ref)
        assertEquals(5_000L, message.dateMs)
        assertEquals(4_000L, message.dateSentMs)
        assertTrue("body", message.body == "one two")
        assertNull(message.notice)
        assertNull(message.subject)
    }

    @Test
    fun onlyANoticeHasANotice() {
        val notice = mmsMessage(mmsRow("m_type" to 130), emptyList(), emptyList()).notice

        assertTrue("transaction", notice?.transactionId == "made-up-transaction")
        assertTrue("location", notice?.contentLocation == "http://mms.example/1")
        assertEquals(300L, notice?.size)
        assertNull(mmsMessage(mmsRow("m_type" to 128), emptyList(), emptyList()).notice)
        assertNull(mmsMessage(mmsRow("m_type" to 130, "m_size" to null), emptyList(), emptyList()).notice?.size)
    }

    @Test
    fun thisPhonesPlaceholderAndRowsOfNoKnownRoleAreLeftOut() {
        val parties =
            mmsParties(
                listOf(
                    MapRow("address" to ADDRESS, "type" to 137),
                    MapRow("address" to "insert-address-token", "type" to 137),
                    MapRow("address" to "", "type" to 151),
                    MapRow("address" to "a@b.example", "type" to 130),
                    MapRow("address" to "+915550000002", "type" to 129),
                    MapRow("address" to null, "type" to 151),
                    MapRow("address" to ADDRESS, "type" to 1),
                ),
            )

        assertEquals(listOf(PartyRole.FROM, PartyRole.TO, PartyRole.CC, PartyRole.BCC), parties.map { it.role })
        assertEquals(listOf(13, 0, 11, 13), parties.map(Party::address).map { it.length })
    }

    @Test
    fun aSubjectIsTurnedBackWithItsCharset() {
        assertTrue("UTF-8", subjectOf(asStored(HINDI), 106) == HINDI)
        assertTrue("no charset", subjectOf(asStored(HINDI), null) == HINDI)
        assertTrue("any charset", subjectOf(asStored(HINDI), 0) == HINDI)
        val utf16 = String(HINDI.toByteArray(Charsets.UTF_16), Charsets.ISO_8859_1)
        assertTrue("UTF-16", subjectOf(utf16, 1015) == HINDI)
        assertTrue("Latin 1", subjectOf("caf\u00e9", 4) == "caf\u00e9")
    }

    @Test
    fun aSubjectThatCannotBeTurnedBackIsKeptAsItIs() {
        assertTrue("unknown charset", subjectOf("made-up", 9_999) == "made-up")
        assertTrue("not UTF-8", subjectOf("caf\u00e9", null) == "caf\u00e9")
        assertTrue("never read as bytes", subjectOf(HINDI, 106) == HINDI)
    }

    @Test
    fun noSubjectAndAnEmptySubjectStayApart() {
        assertNull(subjectOf(null, 106))
        assertTrue("empty", subjectOf("", 106) == "")
    }

    @Test
    fun partsAreNumberedBySequenceThenRow() {
        val parts =
            storedParts(
                listOf(
                    PartRow(8, 1, "text/plain", "c"),
                    PartRow(5, 1, "text/plain", "b"),
                    PartRow(9, null, "text/plain", "a"),
                ),
            ) { null }

        assertEquals(listOf(0, 1, 2), parts.map { it.index })
        assertTrue("order", parts.joinToString("") { it.text.orEmpty() } == "abc")
    }

    @Test
    fun aFileIsHashedAsAStream() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        var largestRead = 0
        val stream =
            object : ByteArrayInputStream(bytes) {
                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    largestRead = maxOf(largestRead, len)
                    return super.read(b, off, minOf(len, 1_000))
                }
            }

        val part = storedParts(listOf(PartRow(4, 0, "image/jpeg", null))) { stream }.single()

        assertNull(part.text)
        assertEquals(200_000L, part.byteLength)
        assertEquals(sha(bytes), part.sha256)
        assertEquals(64 * 1024, largestRead)
    }

    @Test
    fun bytesThatCannotBeReadHaveNoHash() {
        val broken =
            object : InputStream() {
                override fun read(): Int = throw IOException("made up")
            }
        val rows = listOf(PartRow(1, 0, "image/jpeg", null))

        listOf<(Long) -> InputStream?>({ null }, { broken }, { throw SecurityException("made up") }).forEach {
            val part = storedParts(rows, it).single()
            assertNull(part.sha256)
            assertEquals(0L, part.byteLength)
        }
    }

    @Test
    fun aPartKeptAsTextThatIsNotPlainTextIsHashed() {
        val part = storedParts(listOf(PartRow(1, 0, "text/html", HINDI))) { error("not opened") }.single()

        assertNull(part.text)
        assertEquals(HINDI.toByteArray().size.toLong(), part.byteLength)
        assertEquals(sha(HINDI.toByteArray()), part.sha256)
    }

    @Test
    fun aLayoutPartIsKeptAsTextAndNeverOpened() {
        val part = storedParts(listOf(PartRow(1, 0, "application/smil", null))) { error("not opened") }.single()

        assertTrue("text", part.text == "")
        assertNull(part.sha256)
    }

    @Test
    fun aPictureMessageThatGoesWhileItIsReadIsLeftOut() {
        assertNull(wholeMmsOf(mmsRow(), emptyList(), emptyList()) { false })
        assertEquals(9L, wholeMmsOf(mmsRow(), emptyList(), emptyList()) { true }?.ref?.id)
        val parties = listOf(Party(PartyRole.FROM, ADDRESS))
        assertEquals(9L, wholeMmsOf(mmsRow(), parties, emptyList()) { error("not asked") }?.ref?.id)
    }

    @Test
    fun aDateTooLargeForMillisecondsStaysInRange() {
        assertEquals(9_223_372_036_854_775_000L, mmsStub(mmsRow("date" to Long.MAX_VALUE)).dateMs)
    }
}
