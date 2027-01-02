package com.itoolverse.sabsorted.data

import android.net.Uri
import android.provider.Telephony
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.backup.file.FilePart
import com.itoolverse.sabsorted.backup.restore.locationsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.store.AddedPart
import com.itoolverse.sabsorted.data.store.AddedPicture
import com.itoolverse.sabsorted.data.store.AddedSms
import com.itoolverse.sabsorted.data.store.AndroidAddingStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// Dates in 2004, apart from what else the emulator holds and from the other store tests.
private const val BASE_MS = 1_073_000_000_000L
private const val LINE = "Made-up line."
private const val SMS_INBOX = 1
private const val SMS_SENT = 2
private const val DRAFTS = 3
private const val SMS_FAILED = 5
private const val NO_SIM = -1
private const val SETTLE_MS = 3_000L
private const val TWIN_ROUNDS = 20
private const val NUMBER_DIGITS = 10
private const val LONG_TEXT = 500_000

/**
 * What a restore writes, against Android's own provider. Every row made here is removed by its id and date, and no
 * other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidAddingStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver

    // The rule gives the role for the whole of each test.
    private val access =
        object : SmsAccess {
            override fun isReady() = true
        }
    private val store = AndroidAddingStore(context, access)
    private val madeSms = mutableListOf<Pair<Long, Long>>()
    private val madeMms = mutableListOf<Pair<Long, Long>>()

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        madeSms.forEach { (id, date) -> resolver.delete(Telephony.Sms.CONTENT_URI, "_id=$id AND date=$date", null) }
        madeMms.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
    }

    private fun row(
        uri: Uri,
        vararg columns: String,
    ): List<String?> =
        checkNotNull(resolver.query(uri, arrayOf(*columns), null, null, null)).use {
            assertTrue("No row", it.moveToFirst())
            columns.indices.map(it::getString)
        }

    private fun smsUri(id: Long) = "content://sms/$id".toUri()

    private fun mmsUri(id: Long) = "content://mms/$id".toUri()

    private fun sms(
        address: String?,
        box: MessageBox,
        dateMs: Long,
        isRead: Boolean = true,
    ): Long {
        val id = store.insertSms(AddedSms(address, LINE, dateMs, dateMs - 1_000, box, isRead))
        assertTrue("SMS refused", id > 0)
        madeSms += id to dateMs
        return id
    }

    private fun draft(
        trId: String,
        box: MessageBox,
        dateMs: Long,
        parties: List<Party> = listOf(Party(PartyRole.FROM, phoneSender(1))),
        chat: Set<String> = setOf(phoneSender(1)),
    ): Long {
        val picture = AddedPicture(trId, parties, chat, dateMs, dateMs, box, true, null, true, 10)
        val id = store.insertDraft(picture)
        assertTrue("Draft refused", id > 0)
        madeMms += id to dateMs / 1_000
        return id
    }

    // As a restore makes it.
    private fun made(
        index: Int,
        name: String,
    ) = AddedPart(
        index,
        "image/jpeg",
        name,
        null,
        locationsOf(listOf(FilePart(index, "image/jpeg", name)))[index],
    )

    private fun bytesPart(
        messageId: Long,
        index: Int,
        name: String,
        bytes: ByteArray,
    ): Long {
        val id = store.addPart(messageId, made(index, name))
        assertTrue("Part refused", id > 0)
        checkNotNull(store.openPart(id)) { "No stream" }.use { it.write(bytes) }
        return id
    }

    private fun read(partId: Long) =
        checkNotNull(resolver.openInputStream("content://mms/part/$partId".toUri())).use { it.readBytes() }

    private fun partCount(messageId: Long) =
        checkNotNull(resolver.query("content://mms/$messageId/part".toUri(), arrayOf("_id"), null, null, null))
            .use { it.count }

    @Test
    fun anOldSmsKeepsItsBoxDatesAndNoSimAndHasAThread() {
        val cases =
            listOf(
                Triple(phoneSender(1), MessageBox.INBOX, SMS_INBOX),
                Triple(phoneSender(1), MessageBox.SENT, SMS_SENT),
                Triple(phoneSender(1), MessageBox.FAILED, SMS_FAILED),
                Triple(null, MessageBox.INBOX, SMS_INBOX),
            )
        val made =
            cases.mapIndexed { index, (address, box, _) ->
                sms(address, box, BASE_MS + index * 10_000, isRead = index % 2 == 0)
            }
        // A failed one must not be taken up and sent.
        Thread.sleep(SETTLE_MS)

        made.forEachIndexed { index, id ->
            val box = cases[index].second
            val date = BASE_MS + index * 10_000
            val found = row(smsUri(id), "type", "sub_id", "date", "date_sent", "read", "seen", "thread_id")
            val expected =
                listOf(
                    cases[index].third.toString(),
                    NO_SIM.toString(),
                    date.toString(),
                    (date - 1_000).toString(),
                    // Android stores a sent one as read, whatever is asked.
                    if (box == MessageBox.SENT || index % 2 == 0) "1" else "0",
                    "1",
                )
            assertEquals("row $index", expected, found.dropLast(1))
            // Android 17 gives a message with no address no thread. The message itself is there all the same.
            if (cases[index].first != null) assertTrue("thread $index", (found.last()?.toLong() ?: 0) > 0)
        }
    }

    // A restore knows its rows by sender, time and text: a store that keeps them in another form shows here.
    @Test
    fun oddValuesComeBackAsTheyWereGiven() {
        val number = phoneSender(1).takeLast(NUMBER_DIGITS)
        val cases =
            listOf(
                number to "  $LINE  ",
                number to "\n\n$LINE\n",
                number to "$LINE\r\n$LINE\r$LINE\n",
                number to "$LINE \uD83D\uDE00 \uD83C\uDDEE\uD83C\uDDF3",
                number to "",
                number to "x".repeat(LONG_TEXT),
                number to LINE,
                "+91$number" to LINE,
                "0$number" to LINE,
                "5550" to LINE,
                "AD-MADEUP-S" to LINE,
                "" to LINE,
            )
        val changed = mutableListOf<String>()
        cases.forEachIndexed { index, (address, body) ->
            // Not a whole second, so that a time cut to seconds shows.
            val date = BASE_MS + 800_000 + index * 10_000 + 123
            val id = store.insertSms(AddedSms(address, body, date, null, MessageBox.INBOX, true))
            if (id <= 0) {
                changed += "case $index refused"
            } else {
                madeSms += id to date
                val found = row(smsUri(id), "address", "body", "date")
                // No text in what is reported: the number of the case and the column.
                if (found[0].orEmpty() != address) changed += "case $index address"
                if (found[1] != body) changed += "case $index body"
                if (found[2] != date.toString()) changed += "case $index date"
            }
        }

        assertEquals(emptyList<String>(), changed)
    }

    @Test
    fun aDraftStaysADraftUntilItsOneRowIsMoved() {
        listOf(MessageBox.INBOX to SMS_INBOX, MessageBox.SENT to SMS_SENT, MessageBox.FAILED to SMS_FAILED)
            .forEachIndexed { index, (box, number) ->
                val date = BASE_MS + 100_000 + index * 10_000
                val id = draft("made-up-move-$index", box, date)
                val other = draft("made-up-stay-$index", box, date + 1_000)
                assertEquals(DRAFTS.toString(), row(mmsUri(id), "msg_box")[0])

                assertFalse("wrong id of ours", store.moveToBox(id, "made-up-stay-$index", box, false))
                assertTrue("case $index", store.moveToBox(id, "made-up-move-$index", box, false))

                assertEquals(listOf(number.toString(), "0", "1"), row(mmsUri(id), "msg_box", "read", "seen"))
                assertEquals("-1", row(mmsUri(id), "sub_id")[0])
                assertEquals(DRAFTS.toString(), row(mmsUri(other), "msg_box")[0])
                assertFalse("no draft any more", store.moveToBox(id, "made-up-move-$index", box, true))
            }
    }

    @Test
    fun aSentOneWithoutASenderAndOneWithNobodyAreWritten() {
        val date = BASE_MS + 200_000
        val sent =
            draft(
                "made-up-nofrom",
                MessageBox.SENT,
                date,
                listOf(Party(PartyRole.TO, phoneSender(2))),
                setOf(phoneSender(2)),
            )
        val nobody = draft("made-up-nobody", MessageBox.INBOX, date + 1_000, emptyList(), emptySet())

        assertTrue(store.moveToBox(sent, "made-up-nofrom", MessageBox.SENT, true))
        assertTrue(store.moveToBox(nobody, "made-up-nobody", MessageBox.INBOX, true))

        assertTrue("thread of sent", checkNotNull(row(mmsUri(sent), "thread_id")[0]).toLong() > 0)
        // Android gives a row its thread or leaves it: either way the message is there.
        assertEquals(SMS_INBOX.toString(), row(mmsUri(nobody), "msg_box")[0])
    }

    @Test
    fun partsKeepTheirPlaceTypeTextAndBytes() {
        val id = draft("made-up-parts", MessageBox.INBOX, BASE_MS + 300_000)
        val layout = store.addPart(id, AddedPart(-1, "application/smil", "smil.xml", "<smil/>", "smil.xml"))
        val words = store.addPart(id, AddedPart(0, "text/plain; charset=utf-8", "t.txt", "नमस्ते $LINE", "t.txt"))
        val empty = store.addPart(id, AddedPart(1, "text/plain", "e.txt", "", "e.txt"))
        val bytes = ByteArray(70_000) { (it % 251).toByte() }
        val image = bytesPart(id, 2, "i.jpg", bytes)
        assertTrue(layout > 0 && words > 0 && empty > 0)

        assertEquals(4, partCount(id))
        val found =
            checkNotNull(
                resolver.query("content://mms/$id/part".toUri(), arrayOf("_id", "seq", "ct", "text"), null, null, null),
            ).use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        put(
                            cursor.getLong(0),
                            listOf(cursor.getString(1), cursor.getString(2), cursor.getString(3)),
                        )
                    }
                }
            }
        assertEquals(listOf("0", "text/plain; charset=utf-8", "नमस्ते $LINE"), found[words])
        assertEquals(listOf("1", "text/plain", ""), found[empty])
        assertEquals(listOf("-1", "application/smil", "<smil/>"), found[layout])
        assertArrayEquals(bytes, read(image))
    }

    @Test
    fun twoPartsOfOneNameDoNotShareAFile() {
        val id = draft("made-up-twins", MessageBox.INBOX, BASE_MS + 400_000)
        var shared = 0
        repeat(TWIN_ROUNDS) { round ->
            val first = store.addPart(id, AddedPart(round * 2, "image/jpeg", "same$round.jpg", null, "same$round.jpg"))
            val second =
                store.addPart(
                    id,
                    AddedPart(round * 2 + 1, "image/jpeg", "same$round.jpg", null, "same$round.jpg"),
                )
            val one = ByteArray(100) { 1 }
            val two = ByteArray(200) { 2 }
            checkNotNull(store.openPart(first)).use { it.write(one) }
            checkNotNull(store.openPart(second)).use { it.write(two) }
            if (!read(first).contentEquals(one) || !read(second).contentEquals(two)) shared++
        }

        assertEquals("pairs of $TWIN_ROUNDS that shared a file", 0, shared)
    }

    // Android names a part's file after its location, and refuses one over about 230 bytes.
    @Test
    fun aPartWithAVeryLongNameTakesItsBytes() {
        val id = draft("made-up-long", MessageBox.INBOX, BASE_MS + 500_000)
        val bytes = byteArrayOf(1, 2, 3)

        val part = bytesPart(id, 0, "n".repeat(600) + ".jpg", bytes)

        assertArrayEquals(bytes, read(part))
    }

    @Test
    fun deletingADraftTakesItsPartsAndNothingElse() {
        val date = BASE_MS + 600_000
        val gone = draft("made-up-gone", MessageBox.INBOX, date)
        val kept = draft("made-up-kept", MessageBox.INBOX, date + 1_000)
        bytesPart(gone, 0, "g.jpg", byteArrayOf(1))
        val keptPart = bytesPart(kept, 0, "k.jpg", byteArrayOf(2))

        assertTrue(store.deleteDraft(gone, "made-up-gone"))

        assertEquals(0, partCount(gone))
        assertArrayEquals(byteArrayOf(2), read(keptPart))

        assertTrue(store.moveToBox(kept, "made-up-kept", MessageBox.INBOX, true))
        store.deleteDraft(kept, "made-up-kept")
        assertEquals("a message outside the drafts", SMS_INBOX.toString(), row(mmsUri(kept), "msg_box")[0])
        assertEquals(1, partCount(kept))
    }

    @Test
    fun aSendRequestInFailedIsNotQueued() {
        val date = BASE_MS + 700_000
        val id =
            draft(
                "made-up-failed",
                MessageBox.FAILED,
                date,
                listOf(Party(PartyRole.TO, phoneSender(2))),
                setOf(phoneSender(2)),
            )
        assertTrue(store.moveToBox(id, "made-up-failed", MessageBox.FAILED, true))
        Thread.sleep(SETTLE_MS)

        val queued =
            checkNotNull(resolver.query("content://mms-sms/pending".toUri(), null, null, null, null)).use { cursor ->
                val column = cursor.getColumnIndexOrThrow("msg_id")
                generateSequence { if (cursor.moveToNext()) cursor.getLong(column) else null }.toList()
            }

        assertFalse("waits to be sent", id in queued)
        assertEquals(SMS_FAILED.toString(), row(mmsUri(id), "msg_box")[0])
    }
}
