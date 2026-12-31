package com.itoolverse.sabsorted.lab.parts

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class PartsCommandsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun database(name: String): File {
        val file = File(folder.root, name)
        val connection = BundledSQLiteDriver().open(file.path)
        connection.execSQL("CREATE TABLE IF NOT EXISTS t (x INTEGER)")
        connection.close()
        return file
    }

    private fun write(file: File) {
        val connection = BundledSQLiteDriver().open(file.path)
        try {
            connection.execSQL("INSERT INTO t VALUES (1)")
        } finally {
            connection.close()
        }
    }

    @Test
    fun `a held database takes no write until it is let go`() {
        val file = database("user.db")
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder =
            thread {
                holdLocked(listOf(file), onHeld = { held.countDown() }) { release.await() }
            }
        held.await()

        assertThrows(Exception::class.java) { write(file) }
        release.countDown()
        holder.join()
        write(file)
    }

    @Test
    fun `made unreadable and readable again, with the files beside it`() {
        val file = database("derived.db")
        val beside = File(file.path + "-wal").apply { writeText("x") }

        setReadable(listOf(file), false)
        assertTrue(!file.canRead() && !beside.canRead())
        setReadable(listOf(file), true)

        assertTrue(file.canRead() && file.canWrite() && beside.canRead())
    }

    @Test
    fun `lists ids, states and times and nothing of a message`() {
        val held = StoredHeldFiles(File(folder.root, "incoming_hold"), ReserveFile(File(folder.root, "reserve")), 1)
        val secret = "made-up words 42".toByteArray()
        val id = held.hold(HeldMessage.Notice(secret, isReadable = true, subId = 1, arrivedAtMs = 1234))!!
        held.markTried(id)
        val user = File(folder.root, "user.db")
        BundledSQLiteDriver().open(user.path).apply {
            execSQL(
                "CREATE TABLE send (id INTEGER, state TEXT, attempt INTEGER, part_count INTEGER, " +
                    "provider_id INTEGER, kind TEXT, message_date_ms INTEGER, handed_at INTEGER, body TEXT)",
            )
            execSQL("INSERT INTO send VALUES (7, 'SENT', 1, 3, 55, 'SMS', 99, 100, 'made-up msg 000043 words')")
            execSQL(
                "CREATE TABLE send_part (send_id INTEGER, attempt INTEGER, part_index INTEGER, " +
                    "sent_result INTEGER, delivery_result TEXT)",
            )
            execSQL("INSERT INTO send_part VALUES (7, 1, 0, -1, NULL)")
            execSQL(
                "CREATE TABLE mms_download (operation_id INTEGER, provider_id INTEGER, state TEXT, " +
                    "new_provider_id INTEGER, ack_state TEXT)",
            )
            execSQL("INSERT INTO mms_download VALUES (3, 8, 'MMS_READY', 9, 'SENT')")
            execSQL("CREATE TABLE draft (updated_at INTEGER, body TEXT)")
            execSQL("INSERT INTO draft VALUES (5, 'made-up msg 000044 words')")
            close()
        }

        val found = listing(held.list(), user)

        assertEquals(listOf(mapOf("id" to id, "at" to 1234L, "tried" to true, "alerted" to false)), found["held"])
        assertEquals("SENT", (found["sends"] as List<Map<*, *>>).single()["state"])
        assertEquals(43L, (found["sends"] as List<Map<*, *>>).single()["msg"])
        assertEquals(listOf(mapOf("at" to 5L, "msg" to 44L)), found["drafts"])
        assertEquals(1, (found["parts"] as List<*>).size)
        assertEquals(9L, (found["downloads"] as List<Map<*, *>>).single()["new"])
        assertTrue("made-up" !in found.toString() && "words" !in found.toString())
    }

    @Test
    fun `a database that cannot be read is said so`() {
        val found = listing(emptyList(), File(folder.root, "none.db"))

        assertEquals(1, found["unreadable"])
    }
}
