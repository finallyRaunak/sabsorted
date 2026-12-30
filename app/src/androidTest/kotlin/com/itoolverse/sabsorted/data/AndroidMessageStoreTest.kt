// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data

import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.AndroidMessageStore
import com.itoolverse.sabsorted.data.store.AndroidPhoneFacts
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.lab.WithoutSmsRole
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.security.MessageDigest

private const val HINDI_TEXT = "यह एक बनावटी परीक्षण संदेश है।"
private const val HINDI_SUBJECT = "बनावटी विषय"

// Dates in 2001, apart from what else the emulator holds. Picture message dates are whole seconds.
private const val BASE_MS = 1_000_000_000_000L
private const val SECOND = 1_000L

private const val PAGED_SMS = 1_000
private const val PAGED_MMS = 203
private const val SHARED_DATE = 5
private const val CHANGE_WAIT_MS = 10_000L
private const val PAGE_OF_LATE = 2

/**
 * The store against Android's own provider. The emulator may hold other messages: every row made here is
 * removed by its id and date, and no other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidMessageStoreTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val store = AndroidMessageStore(context, AndroidPhoneFacts(context))
    private val madeSms = mutableListOf<Pair<Long, Long>>()
    private val madeMms = mutableListOf<Pair<Long, Long>>()

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        madeSms.forEach { (id, date) -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date=$date", null) }
        madeMms.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    @Test
    fun anSmsAndAPictureMessageWithTheSameIdStayTwo() =
        runBlocking {
            val mms = mms(BASE_MS)
            val sms = sms(BASE_MS, id = mms)
            assumeTrue("The SMS id is taken", sms == mms)

            val both = store.read(listOf(MessageRef(MessageKind.SMS, sms), MessageRef(MessageKind.MMS, mms))).rows()
            val page = store.newestFirst(before(BASE_MS + SECOND), 2).rows()

            assertEquals(2, both.map { it.ref }.toSet().size)
            assertEquals(listOf(MessageKind.SMS, MessageKind.MMS), page.messages.map { it.ref.kind })
        }

    @Test
    fun twoEqualSmsStayTwo() =
        runBlocking {
            val date = BASE_MS + 100 * SECOND
            val made = setOf(sms(date), sms(date))

            val found = store.readAt(MessageKind.SMS, date).rows().map { it.ref.id }

            assertEquals(2, made.size)
            assertTrue(found.containsAll(made))
        }

    @Test
    fun oneSecondHoldsEveryTimeInItAndNoOther() =
        runBlocking {
            val start = BASE_MS + 200 * SECOND
            val inside = listOf(sms(start), sms(start + 1), sms(start + SECOND - 1))
            val outside = listOf(sms(start - 1), sms(start + SECOND))
            val picture = mms(start)

            val found = store.readInSecond(MessageKind.SMS, start).rows().map { it.ref.id }
            val pictures = store.readInSecond(MessageKind.MMS, start).rows().map { it.ref.id }

            assertTrue(found.containsAll(inside))
            assertTrue(found.none { it in outside })
            assertTrue(picture in pictures)
        }

    @Test
    fun pagingGivesEachMessageOnce() =
        runBlocking {
            val start = BASE_MS + 1_000 * SECOND
            // Several messages share each date, of both kinds.
            val made =
                List(PAGED_SMS) { MessageRef(MessageKind.SMS, sms(start + it / SHARED_DATE * SECOND)) } +
                    List(PAGED_MMS) { MessageRef(MessageKind.MMS, mms(start + it / SHARED_DATE * SECOND)) }
            val end = start + PAGED_SMS * SECOND

            listOf(1, 7, 500).forEach { limit ->
                var position = before(end)
                val read = mutableListOf<MessageRef>()
                do {
                    val page = store.newestStubs(position, limit).rows()
                    assertTrue("limit $limit", page.stubs.size <= limit)
                    read += page.stubs.filter { it.dateMs >= start }.map { it.ref }
                    position = page.next
                } while (!page.isLast && page.stubs.lastOrNull()?.let { it.dateMs >= start } == true)

                assertEquals("repeated at limit $limit", read.size, read.toSet().size)
                assertTrue("missing at limit $limit", read.toSet().containsAll(made))
            }
            listOf(7, 500).forEach { limit ->
                var position = before(end)
                val read = mutableListOf<MessageRef>()
                do {
                    val page = store.newestFirst(position, limit).rows()
                    assertTrue("limit $limit", page.messages.size <= limit)
                    read += page.messages.filter { it.dateMs >= start }.map { it.ref }
                    position = page.next
                } while (!page.isLast && page.messages.lastOrNull()?.let { it.dateMs >= start } == true)

                assertEquals("repeated at limit $limit", read.size, read.toSet().size)
                assertTrue("missing at limit $limit", read.toSet().containsAll(made))
            }

            val smsIds = made.filter { it.kind == MessageKind.SMS }.map { it.id }
            val byId = store.stubs(MessageKind.SMS, smsIds.min() - 1, 500).rows().map { it.ref.id }
            assertEquals(smsIds.sorted().take(500), byId.filter { it in smsIds })
        }

    @Test
    fun stubsAskedForByIdAreThoseThatExist() =
        runBlocking {
            val date = BASE_MS + 5_000 * SECOND
            val sms = MessageRef(MessageKind.SMS, sms(date))
            val mms = MessageRef(MessageKind.MMS, mms(date))
            // More than Android takes in one question on its older versions, and none of them there.
            val gone = List(1_200) { MessageRef(MessageKind.SMS, Long.MAX_VALUE - it) }

            val asked = store.stubsAt(gone + sms + mms).rows()
            val walked = store.stubs(MessageKind.SMS, sms.id - 1, 1).rows()

            assertEquals(setOf(sms to date, mms to date), asked.map { it.ref to it.dateMs }.toSet())
            assertEquals(walked.single(), asked.single { it.ref == sms })
        }

    @Test
    fun partiesAreThoseOfTheWholeReadWithNoText() =
        runBlocking {
            val date = BASE_MS + 9_000 * SECOND
            val sms = MessageRef(MessageKind.SMS, sms(date, sender = phoneSender(6)))
            val group = mms(date, subject = HINDI_SUBJECT)
            address(group, 137, phoneSender(7))
            address(group, 151, phoneSender(8))
            address(group, 151, "insert-address-token")
            part(group, 0, "text/plain", text = HINDI_TEXT)
            val mms = MessageRef(MessageKind.MMS, group)
            val gone = MessageRef(MessageKind.SMS, Long.MAX_VALUE)

            val light = store.readParties(listOf(sms, mms, gone)).rows().associateBy { it.ref }
            val whole = store.read(listOf(sms, mms)).rows()

            assertEquals(setOf(sms, mms), light.keys)
            whole.forEach { message ->
                val header = light.getValue(message.ref)
                assertTrue("text", header.body.isEmpty() && header.subject == null && header.parts.isEmpty())
                assertEquals(
                    message.parties.map { it.role to it.address },
                    header.parties.map { it.role to it.address },
                )
                assertEquals(
                    listOf(message.box, message.dateMs, message.dateSentMs, message.subId, message.threadId),
                    listOf(header.box, header.dateMs, header.dateSentMs, header.subId, header.threadId),
                )
            }
        }

    @Test
    fun aRowWithATextDateAndBytesForTextIsStillListed() =
        runBlocking {
            val values =
                ContentValues().apply {
                    put("address", phoneSender(5))
                    put("body", "Made-up.".toByteArray())
                    put("date", "made-up")
                    put("type", Telephony.Sms.MESSAGE_TYPE_SENT)
                }
            val id = inserted(Telephony.Sms.CONTENT_URI, values)
            assertTrue("The store refused a row", id > 0)

            try {
                val page = store.newestFirst(before(1), 500).rows()
                val row = page.messages.single { it.ref == MessageRef(MessageKind.SMS, id) }

                assertEquals(0L, row.dateMs)
                assertTrue("text", row.body == "Made-up.")
            } finally {
                resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date='made-up'", null)
            }
        }

    @Test
    fun aTextOfThreeMegabytesHidesNeitherItselfNorItsNeighbours() =
        runBlocking<Unit> {
            val date = BASE_MS + 7_000 * SECOND
            val older = sms(date, body = "Made-up older.", box = Telephony.Sms.MESSAGE_TYPE_SENT)
            val big = hugeSms(date + SECOND, "x".repeat(3 * 1024 * 1024))
            assumeTrue("The store refused a row with a text of 3 MB, so there is none to read", big > 0)
            val newer = sms(date + 2 * SECOND, body = "Made-up newer.", box = Telephony.Sms.MESSAGE_TYPE_SENT)

            assertReadAroundTheBigOne(date, older, big, newer)
        }

    // The provider takes about 1 MB in one call, so a row over the 2 MB of a cursor window is made in two.
    @Test
    fun aRowTooBigForACursorWindowHidesNeitherItselfNorItsNeighbours() =
        runBlocking<Unit> {
            val date = BASE_MS + 8_000 * SECOND
            // 380,000 characters are 1.1 MB in the window.
            val long = "क".repeat(380_000)
            val older = sms(date, body = "Made-up older.", box = Telephony.Sms.MESSAGE_TYPE_SENT)
            val big = hugeSms(date + SECOND, long)
            assumeTrue("The store refused a long text", big > 0)
            val second = ContentValues().apply { put("address", long) }
            val changed =
                runCatching { resolver.update(Telephony.Sms.CONTENT_URI, second, "_id=$big", null) }.getOrDefault(0)
            assumeTrue("The store refused a second long value", changed == 1)
            val newer = sms(date + 2 * SECOND, body = "Made-up newer.", box = Telephony.Sms.MESSAGE_TYPE_SENT)

            val read = assertReadAroundTheBigOne(date, older, big, newer)

            // Each column fits a window by itself.
            assertTrue("long text", read.body == long)
            assertTrue("long address", read.parties.single().address == long)
        }

    private fun hugeSms(
        date: Long,
        body: String,
    ): Long {
        val values =
            ContentValues().apply {
                put("address", phoneSender(6))
                put("body", body)
                put("date", date)
                put("type", Telephony.Sms.MESSAGE_TYPE_SENT)
                put("read", 1)
            }
        val id = runCatching { inserted(Telephony.Sms.CONTENT_URI, values) }.getOrDefault(0)
        if (id > 0) madeSms += id to date
        return id
    }

    /** Pages, reads and lists three SMS a second apart from [date], and gives the middle one as read. */
    private suspend fun assertReadAroundTheBigOne(
        date: Long,
        older: Long,
        big: Long,
        newer: Long,
    ): StoredMessage {
        val refs = listOf(newer, big, older).map { MessageRef(MessageKind.SMS, it) }
        val dates = listOf(date + 2 * SECOND, date + SECOND, date)
        val bigOnes = mutableListOf<StoredMessage>()

        fun check(messages: List<StoredMessage>) {
            val mine = messages.filter { it.ref in refs }.sortedByDescending { it.dateMs }
            assertEquals(refs, mine.map { it.ref })
            assertEquals(dates, mine.map { it.dateMs })
            assertTrue("newer", mine[0].body == "Made-up newer.")
            assertTrue("older", mine[2].body == "Made-up older.")
            bigOnes += mine[1]
        }

        listOf(1, 500).forEach { limit ->
            var position = before(date + 3 * SECOND)
            val paged = mutableListOf<StoredMessage>()
            var pages = 0
            do {
                val page = store.newestFirst(position, limit).rows()
                paged += page.messages
                position = page.next
            } while (!page.isLast && ++pages < 3 && page.messages.lastOrNull()?.let { it.dateMs >= date } == true)
            check(paged)
        }
        check(store.read(refs).rows())
        check(store.read(refs).rows())
        val stubs = store.stubs(MessageKind.SMS, refs.minOf { it.id } - 1, 500).rows().filter { it.ref in refs }
        assertEquals(refs.zip(dates).toSet(), stubs.map { it.ref to it.dateMs }.toSet())
        val first = bigOnes.first()
        bigOnes.forEach { assertTrue("the same on every read", it.body == first.body && it.sender == first.sender) }
        return first
    }

    @Test
    fun textSubjectAndPictureAreReadBack() =
        runBlocking {
            val date = BASE_MS + 3_000 * SECOND
            val picture = ByteArray(200_000) { (it % 251).toByte() }
            val sms = sms(date, body = HINDI_TEXT)
            val mms = mms(date, subject = HINDI_SUBJECT)
            address(mms, 137, phoneSender(1))
            address(mms, 151, "insert-address-token")
            part(mms, 1, "image/jpeg", bytes = picture)
            part(mms, 0, "text/plain", text = HINDI_TEXT)
            val refs = listOf(MessageRef(MessageKind.SMS, sms), MessageRef(MessageKind.MMS, mms))

            val read = store.read(refs).rows().associateBy { it.ref.kind }
            val again = store.read(refs).rows().associateBy { it.ref.kind }

            val text = read.getValue(MessageKind.SMS)
            val message = read.getValue(MessageKind.MMS)
            assertTrue("SMS text", text.body == HINDI_TEXT)
            assertTrue("subject", message.subject == HINDI_SUBJECT)
            assertTrue("MMS text", message.body == HINDI_TEXT)
            assertEquals(listOf(PartyRole.FROM), message.parties.map { it.role })
            assertEquals(date, message.dateMs)
            assertEquals(MessageBox.INBOX, message.box)
            assertEquals(listOf(0, 1), message.parts.map { it.index })
            assertEquals(picture.size.toLong(), message.parts[1].byteLength)
            assertEquals(sha(picture), message.parts[1].sha256)
            assertEquals(message.parts[1].sha256, again.getValue(MessageKind.MMS).parts[1].sha256)
        }

    @Test
    fun aNoticeIsReadWithWhatItSays() =
        runBlocking {
            val id = mms(BASE_MS + 4_000 * SECOND, type = 130)

            val notice =
                store
                    .read(listOf(MessageRef(MessageKind.MMS, id)))
                    .rows()
                    .single()
                    .notice

            assertTrue("transaction", notice?.transactionId == "made-up")
            assertTrue("location", notice?.contentLocation == "http://mms.example/made-up")
            assertEquals(300L, notice?.size)
        }

    @Test
    fun aReceivedSmsIsSavedUnreadAndCanBeMarkedRead() =
        runBlocking {
            val date = BASE_MS + 5_000 * SECOND
            val before = store.count().rows()
            val announced = async(start = CoroutineStart.UNDISPATCHED) { store.changes().first() }
            // Lets the collector register before the change is made.
            yield()
            val id = store.insertIncoming(NewSms(phoneSender(2), "Made-up.", date, date - 1, null))
            assertTrue("refused", id > 0)
            madeSms += id to date
            val ref = MessageRef(MessageKind.SMS, id)

            withTimeout(CHANGE_WAIT_MS) { announced.await() }
            val saved = store.read(listOf(ref)).rows().single()
            assertTrue(!saved.isRead)
            assertEquals(date - 1, saved.dateSentMs)
            assertTrue(store.count().rows() > before)
            assertTrue(store.highestIds().rows().sms >= id)
            val shown = listOf(handleOf(saved))
            assertEquals(1, store.setRead(shown, true, OwnNumbers()).rows())
            assertEquals(0, store.setRead(shown, true, OwnNumbers()).rows())
            assertTrue(
                store
                    .read(listOf(ref))
                    .rows()
                    .single()
                    .isRead,
            )
        }

    @Test
    fun aMessageThatTookTheIdJustBeforeTheUpdateIsNotMarkedRead() =
        runBlocking<Unit> {
            val date = BASE_MS + 10_000 * SECOND
            val id = sms(date)
            val picture = mms(date)
            val refs = listOf(MessageRef(MessageKind.SMS, id), MessageRef(MessageKind.MMS, picture))
            val shown = store.read(refs).rows().map { handleOf(it) }
            // Stands for another message in the row: first other text at the same date, then another date.
            val others =
                listOf<() -> Unit>(
                    { change(Telephony.Sms.CONTENT_URI, id, "body", "Made-up other.") },
                    {
                        change(Telephony.Sms.CONTENT_URI, id, "date", date + SECOND)
                        change(Telephony.Mms.CONTENT_URI, picture, "date", date / SECOND + 1)
                        madeSms += id to date + SECOND
                        madeMms += picture to date / SECOND + 1
                    },
                )

            others.forEachIndexed { index, swap ->
                val swapping = AndroidMessageStore(context, AndroidPhoneFacts(context), beforeMarking = swap)
                val asked = if (index == 0) shown.take(1) else shown
                // Made as shown again for the second round, apart from what that round changes.
                change(Telephony.Sms.CONTENT_URI, id, "body", "Made-up test message.")

                assertEquals("swap $index", 0, swapping.setRead(asked, false, OwnNumbers()).rows())

                assertTrue("swap $index", store.read(refs).rows().all { it.isRead })
            }
        }

    @Test
    fun messagesSentMoreThanADayAfterTheirDateAreTold() =
        runBlocking {
            val date = BASE_MS + 7_000 * SECOND
            val day = 86_400 * SECOND
            val late = setOf(sms(date, dateSent = date + day + SECOND), sms(date, dateSent = date + day + 1))
            val inTime = listOf(date + day - SECOND, date + day, 0L, null).map { sms(date, dateSent = it) }
            val latePicture = mms(date, dateSent = date + day + SECOND)
            val pictures = listOf(date + day - SECOND, date + day, 0L, null).map { mms(date, dateSent = it) }

            val sms = sentLaterAmong(MessageKind.SMS, late + inTime)
            val mms = sentLaterAmong(MessageKind.MMS, pictures + latePicture)

            assertEquals(late, sms.map { it.ref.id }.toSet())
            assertEquals(listOf(latePicture), mms.map { it.ref.id })
            assertEquals(date + day + SECOND, mms.single().dateSentMs)
        }

    @Test
    fun anSmsStubCarriesTheMarkOfItsParties() =
        runBlocking {
            val date = BASE_MS + 8_000 * SECOND
            val ids = listOf(sms(date), sms(date, box = Telephony.Sms.MESSAGE_TYPE_SENT, sender = phoneSender(3)))
            val refs = ids.map { MessageRef(MessageKind.SMS, it) }

            val stubs = store.stubsAt(refs).rows().associate { it.ref to it.partyMark }
            val read = store.read(refs).rows().associate { it.ref to partyMarkOf(it.parties) }

            assertEquals(refs.toSet(), stubs.keys)
            assertEquals(read, stubs)
        }

    @Test
    fun whoWasWrittenToIsRead() =
        runBlocking {
            val date = BASE_MS + 6_000 * SECOND
            sms(date, box = Telephony.Sms.MESSAGE_TYPE_SENT, sender = phoneSender(3))
            val mms = mms(date, box = "sent", type = 128)
            address(mms, 151, phoneSender(4))

            val written = store.writtenTo().rows()

            assertTrue(written.containsAll(listOf(phoneSender(3), phoneSender(4))))
        }

    @Test
    fun aWrongPositionNeverCrashes() =
        runBlocking {
            val wrong =
                listOf(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE).map {
                    StorePosition(StorePosition.At(it, it), StorePosition.At(it, it))
                }

            wrong.forEach { position ->
                assertTrue(store.newestFirst(position, 5) is StoreAnswer.Rows)
                assertTrue(store.newestStubs(position, 0) is StoreAnswer.Rows)
            }
            assertTrue(store.stubs(MessageKind.MMS, Long.MAX_VALUE, -1).rows().isEmpty())
            assertTrue(store.readAt(MessageKind.MMS, 1).rows().isEmpty())
            assertTrue(store.read(emptyList()).rows().isEmpty())
        }

    @Test
    @WithoutSmsRole
    fun withoutTheRoleNothingIsAnswered() =
        runBlocking {
            assumeTrue(!AndroidPhoneFacts(context).isReady())

            assertTrue(store.newestFirst(StorePosition(), 5) === StoreAnswer.NoAccess)
            assertTrue(store.count() === StoreAnswer.NoAccess)
            assertTrue(store.writtenTo() === StoreAnswer.NoAccess)
            assertEquals(0L, store.insertIncoming(NewSms(phoneSender(1), "Made-up.", BASE_MS, null, null)))
        }

    // Page by page to the end, as the lists ask, and of those only the ones made here.
    private suspend fun sentLaterAmong(
        kind: MessageKind,
        made: Collection<Long>,
    ): List<MessageStub> {
        val found = mutableListOf<MessageStub>()
        var after = Long.MIN_VALUE
        do {
            val page = store.sentLater(kind, after, PAGE_OF_LATE).rows()
            found += page
            after = page.lastOrNull()?.ref?.id ?: after
        } while (page.isNotEmpty())
        return found.filter { it.ref.id in made }
    }

    private fun handleOf(message: StoredMessage) = MessageHandle(message.ref, printsOf(message, OwnNumbers()).exact)

    private fun change(
        uri: Uri,
        id: Long,
        column: String,
        value: Any,
    ) {
        val values =
            ContentValues().apply {
                if (value is Long) put(column, value) else put(column, value.toString())
            }
        assertEquals("not changed", 1, resolver.update(uri, values, "_id=$id", null))
    }

    private fun <T> StoreAnswer<T>.rows(): T {
        assertTrue("the store gave no rows", this is StoreAnswer.Rows)
        return (this as StoreAnswer.Rows<T>).value
    }

    private fun before(dateMs: Long) = StorePosition(StorePosition.At(dateMs, 0), StorePosition.At(dateMs, 0))

    private fun inserted(
        uri: Uri,
        values: ContentValues,
    ): Long = resolver.insert(uri, values)?.lastPathSegment?.toLongOrNull() ?: 0

    /** The new row's id. With [id] given, 0 when that id is taken. */
    @Suppress("LongParameterList") // Every column a test sets, each with a default.
    private fun sms(
        date: Long,
        id: Long? = null,
        body: String = "Made-up test message.",
        box: Int = Telephony.Sms.MESSAGE_TYPE_INBOX,
        sender: String = phoneSender(1),
        dateSent: Long? = null,
    ): Long {
        val values =
            ContentValues().apply {
                id?.let { put("_id", it) }
                put("address", sender)
                put("body", body)
                put("date", date)
                put("type", box)
                put("read", 1)
                put("seen", 1)
                dateSent?.let { put("date_sent", it) }
            }
        val made = runCatching { inserted(Telephony.Sms.CONTENT_URI, values) }.getOrDefault(0)
        if (made > 0) madeSms += made to date
        if (id == null) assertTrue("The store refused a row", made > 0)
        return made
    }

    private fun mms(
        dateMs: Long,
        box: String = "inbox",
        type: Int = 132,
        subject: String? = null,
        dateSent: Long? = null,
    ): Long {
        val values =
            ContentValues().apply {
                put("m_type", type)
                dateSent?.let { put("date_sent", it / SECOND) }
                put("date", dateMs / SECOND)
                put("read", 1)
                put("seen", 1)
                // The provider keeps a subject as its bytes read one to a character.
                subject?.let {
                    put("sub", String(it.toByteArray(), Charsets.ISO_8859_1))
                    put("sub_cs", 106)
                }
                if (type == 130) {
                    put("tr_id", "made-up")
                    put("ct_l", "http://mms.example/made-up")
                    put("m_size", 300)
                }
            }
        val id = inserted("content://mms/$box".toUri(), values)
        assertTrue("The store refused a picture message", id > 0)
        madeMms += id to dateMs / SECOND
        return id
    }

    private fun address(
        messageId: Long,
        type: Int,
        number: String,
    ) {
        val values =
            ContentValues().apply {
                put("address", number)
                put("type", type)
                put("charset", 106)
            }
        assertTrue("address", inserted("content://mms/$messageId/addr".toUri(), values) > 0)
    }

    private fun part(
        messageId: Long,
        sequence: Int,
        contentType: String,
        text: String? = null,
        bytes: ByteArray? = null,
    ) {
        val values =
            ContentValues().apply {
                put("seq", sequence)
                put("ct", contentType)
                text?.let {
                    put("chset", 106)
                    put("text", it)
                }
            }
        val id = inserted("content://mms/$messageId/part".toUri(), values)
        assertTrue("part", id > 0)
        if (bytes != null) {
            checkNotNull(resolver.openOutputStream("content://mms/part/$id".toUri())).use { it.write(bytes) }
        }
    }

    private fun sha(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
