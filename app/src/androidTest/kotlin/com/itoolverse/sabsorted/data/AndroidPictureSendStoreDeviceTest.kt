package com.itoolverse.sabsorted.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.AndroidPictureSendStore
import com.itoolverse.sabsorted.data.store.FetchedPart
import com.itoolverse.sabsorted.data.store.OutgoingPicture
import com.itoolverse.sabsorted.data.store.PictureRow
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.lab.SmsRoleRule
import com.itoolverse.sabsorted.messaging.mms.AndroidPictureCodec
import com.itoolverse.sabsorted.messaging.mms.fetchedParts
import com.itoolverse.sabsorted.messaging.mms.pdu.OutgoingPart
import com.itoolverse.sabsorted.messaging.mms.pdu.readSendRequest
import com.itoolverse.sabsorted.messaging.mms.pdu.writeSendRequest
import com.itoolverse.sabsorted.messaging.mms.withLayout
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.random.Random

// Dates in 2002, apart from what else the emulator holds and from the other store tests.
private const val BASE_SECONDS = 1_023_000_000L
private const val TEXT = "Made up, नमस्ते 😀"

/**
 * The writing of a picture message to send against Android's own provider, and Android's own decoder making a
 * large photo smaller. Every row made here is removed by its id and date, and no other row.
 */
@RunWith(AndroidJUnit4::class)
class AndroidPictureSendStoreDeviceTest {
    @get:Rule
    val role = SmsRoleRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver

    // The rule gives the role for the whole of each test.
    private val store =
        AndroidPictureSendStore(
            context,
            object : SmsAccess {
                override fun isReady() = true
            },
        )
    private val made = mutableListOf<Pair<Long, Long>>()
    private val photo = File(context.cacheDir, "made-up-photo.jpg")

    private val sim = SubscriptionManager.getDefaultSmsSubscriptionId().takeIf { it >= 0 }

    // Runs inside the rule, so the app still holds the role.
    @After
    fun removeWhatWasMade() {
        made.forEach { (id, date) -> resolver.delete(Telephony.Mms.CONTENT_URI, "_id=$id AND date=$date", null) }
        photo.delete()
    }

    private fun message(
        dateSeconds: Long,
        vararg recipients: String,
    ) = OutgoingPicture(
        transactionId = "T" + UUID.randomUUID().toString().take(16),
        recipients = recipients.toList(),
        parts =
            listOf(
                FetchedPart("text/plain", TEXT.toByteArray(), TEXT, name = "text_0.txt"),
                FetchedPart("image/jpeg", ByteArray(20_000) { it.toByte() }, null, contentLocation = "1-a.jpg"),
            ),
        dateSeconds = dateSeconds,
        subId = sim,
    )

    private fun draft(message: OutgoingPicture): Long {
        val id = store.insertDraft(message)
        assertTrue("The store refused a draft", id > 0)
        made += id to message.dateSeconds
        return id
    }

    private fun rows(message: OutgoingPicture) = (store.rows(message.transactionId) as StoreAnswer.Rows).value

    @Test
    fun aMessageToOneAndToAGroupIsWrittenReadBackAndMoved() {
        val one = message(BASE_SECONDS, phoneSender(2))
        val group = message(BASE_SECONDS + 1, phoneSender(2), phoneSender(3))

        listOf(one, group).forEach { message ->
            val id = draft(message)
            assertEquals(listOf(PictureRow(id, MessageBox.DRAFT)), rows(message))
            assertTrue("parts refused", store.fill(id, message))
            assertEquals("not read back whole", true, store.isWhole(id, message))

            listOf(MessageBox.FAILED, MessageBox.OUTBOX, MessageBox.SENT).forEach { box ->
                assertTrue("not moved to $box", store.setBox(id, message.transactionId, box, sim))
                assertEquals(listOf(PictureRow(id, box)), rows(message))
                assertEquals("not whole in $box", true, store.isWhole(id, message))
            }
            val row = read("content://mms/$id", arrayOf("m_type", "date", "thread_id")).single()
            assertEquals(listOf("128", "${message.dateSeconds}"), row.take(2))
            assertTrue("no thread", row[2]!!.toLong() > 0)
            val addresses = read("content://mms/$id/addr", arrayOf("type", "address"))
            assertEquals(message.recipients.size, addresses.count { it[0] == "151" })
            assertEquals(1, addresses.count { it[0] == "137" })
        }
    }

    @Test
    fun aRowCutHalfWayIsFoundByItsTransactionAndWrittenAgain() {
        val message = message(BASE_SECONDS + 10, phoneSender(2))
        val cut = draft(message)

        assertEquals(listOf(PictureRow(cut, MessageBox.DRAFT)), rows(message))
        assertEquals(false, store.isWhole(cut, message))
        assertTrue("not removed", store.delete(cut, message.transactionId))
        val again = draft(message)

        assertTrue(store.fill(again, message))
        assertEquals(true, store.isWhole(again, message))
        assertEquals(listOf(PictureRow(again, MessageBox.DRAFT)), rows(message))
    }

    @Test
    fun theLayoutPartIsKeptWithTheRowAndReadBack() {
        val parts =
            listOf(
                OutgoingPart("text/plain", "text_0.txt", TEXT.toByteArray()),
                OutgoingPart("image/jpeg", "1-a.jpg", ByteArray(1_000) { it.toByte() }),
            )
        val pdu = writeSendRequest("T-made-up", listOf(phoneSender(2)), withLayout(parts))
        val written = fetchedParts(checkNotNull(readSendRequest(pdu)).parts)
        val message =
            OutgoingPicture(
                "T" + UUID.randomUUID().toString().take(16),
                listOf(phoneSender(2)),
                written,
                BASE_SECONDS + 20,
                sim,
            )
        val id = draft(message)

        assertTrue("parts refused", store.fill(id, message))
        assertEquals(true, store.isWhole(id, message))

        val stored = read("content://mms/$id/part", arrayOf("ct", "cl", "text"))
        val layout = stored.single { it[0] == "application/smil" }
        assertTrue("the layout names the picture", "src=\"1-a.jpg\"" in layout[2].orEmpty())
        assertEquals(setOf("smil.xml", "text_0.txt", "1-a.jpg"), stored.map { it[1] }.toSet())
    }

    @Test
    fun aDamagedRowIsSeenAsSuchAndWrittenAnew() {
        val message = message(BASE_SECONDS + 30, phoneSender(2))
        val id = draft(message)
        assertTrue(store.fill(id, message))
        assertTrue(store.setBox(id, message.transactionId, MessageBox.FAILED, sim))
        val picture = read("content://mms/$id/part", arrayOf("_id", "ct")).single { it[1] == "image/jpeg" }
        assertEquals(1, resolver.delete("content://mms/part/${picture[0]}".toUri(), null, null))

        assertEquals(false, store.isWhole(id, message))
        assertTrue("not removed", store.delete(id, message.transactionId))
        val again = draft(message)

        assertTrue(store.fill(again, message))
        assertEquals(true, store.isWhole(again, message))
        assertTrue(store.setBox(again, message.transactionId, MessageBox.FAILED, sim))
        assertEquals(listOf(PictureRow(again, MessageBox.FAILED)), rows(message))
    }

    @Test
    fun aPhotoOfManyPixelsIsMadeSmallerUprightAndWithoutItsPlace() {
        writePhoto(width = 4_000, height = 3_000)

        val picture = checkNotNull(AndroidPictureCodec().open(photo, 1_024, orientation = 6))
        val out = ByteArrayOutputStream()
        picture.use { assertTrue(it.writeJpeg(out, 70)) }
        val bytes = out.toByteArray()

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        // Turned a quarter: the long side is now the height.
        assertEquals(768 to 1_024, bounds.outWidth to bounds.outHeight)
        assertTrue("${bytes.size} bytes", bytes.size < 600 * 1024)
        val exif = ExifInterface(bytes.inputStream())
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
    }

    // Made-up shapes, and a made-up place and camera in its data.
    private fun writePhoto(
        width: Int,
        height: Int,
    ) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val random = Random(1)
        val paint = Paint()
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            repeat(2_000) {
                paint.color = random.nextInt() or Color.BLACK
                drawCircle(random.nextInt(width).toFloat(), random.nextInt(height).toFloat(), 60f, paint)
            }
        }
        photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        ExifInterface(photo.path).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "1/1,2/1,3/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_MAKE, "Made up")
            saveAttributes()
        }
    }

    private fun read(
        uri: String,
        columns: Array<String>,
    ): List<List<String?>> =
        checkNotNull(resolver.query(uri.toUri(), columns, null, null, null)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(columns.indices.map { cursor.getString(it) }) }
        }
}
