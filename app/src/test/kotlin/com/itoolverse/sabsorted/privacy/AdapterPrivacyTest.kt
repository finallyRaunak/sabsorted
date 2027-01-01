// The app's own side of Android's store and of its small files: what Android or a disk throws stays in them.

package com.itoolverse.sabsorted.privacy

import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.db.SafeFiles
import com.itoolverse.sabsorted.data.store.AndroidFetchedStore
import com.itoolverse.sabsorted.data.store.AndroidPictureSendStore
import com.itoolverse.sabsorted.data.store.AndroidPictureStore
import com.itoolverse.sabsorted.data.store.AndroidReceiveStore
import com.itoolverse.sabsorted.data.store.AndroidSendStore
import com.itoolverse.sabsorted.data.store.FetchedStore
import com.itoolverse.sabsorted.data.store.FetchedTables
import com.itoolverse.sabsorted.data.store.NewSms
import com.itoolverse.sabsorted.data.store.PictureSendStore
import com.itoolverse.sabsorted.data.store.PictureStore
import com.itoolverse.sabsorted.data.store.PictureTables
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.store.ReceiveTables
import com.itoolverse.sabsorted.data.store.SendStore
import com.itoolverse.sabsorted.data.store.SmsAccess
import com.itoolverse.sabsorted.data.store.SmsTable
import com.itoolverse.sabsorted.messaging.alert.AlertState
import com.itoolverse.sabsorted.messaging.alert.Counted
import com.itoolverse.sabsorted.messaging.alert.KeyedChatGroups
import com.itoolverse.sabsorted.messaging.alert.StoredAlertStateFile
import com.itoolverse.sabsorted.messaging.alert.StoredSummaryFile
import com.itoolverse.sabsorted.messaging.alert.SummaryState
import com.itoolverse.sabsorted.messaging.hand.Step
import com.itoolverse.sabsorted.messaging.receive.FileAlertFloor
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.receive.ReserveFile
import com.itoolverse.sabsorted.messaging.receive.StoredHeldFiles
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/** A content provider does not throw what has to be declared. */
private val PROVIDER_FAULTS: List<() -> Throwable> =
    listOf(
        { forced(SecurityException(MARK_ALL)) },
        { forced(SQLiteException(MARK_ALL)) },
        { forced(IllegalArgumentException(MARK_ALL)) },
    )

private val READY =
    object : SmsAccess {
        override fun isReady() = true
    }

class AdapterPrivacyTest {
    @get:Rule(order = 0)
    val folder = TemporaryFolder()

    @get:Rule(order = 1)
    internal val watch = Watch()

    private val filler = Filler({ emptyList() })
    private var asked = 0

    private inline fun <reified T> throwing(noinline fault: () -> Throwable): T =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(T::class.java)) { _, _, _ ->
            asked++
            throw fault()
        } as T

    /** Every call of [store], each with marks in all that it is given. */
    private fun <T : Any> callAll(
        face: Class<T>,
        store: (fault: () -> Throwable) -> T,
    ) = PROVIDER_FAULTS.forEach { fault ->
        val made = store(fault)
        face.methods.filterNot { it.isSynthetic || '$' in it.name }.forEach { method ->
            val given = method.genericParameterTypes.map { filler.value(it, 3, MARK_ALL) ?: zeroOf(it as Class<*>) }
            val name = "${face.simpleName}.${method.name}"
            watch.leaving(name) {
                try {
                    watch.look("answer: $name", method.invoke(made, *given.toTypedArray()))
                } catch (wrapped: InvocationTargetException) {
                    throw wrapped.targetException
                }
            }
        }
    }

    private fun zeroOf(type: Class<*>): Any? =
        when (type) {
            Int::class.javaPrimitiveType -> 1
            Long::class.javaPrimitiveType -> 1L
            Boolean::class.javaPrimitiveType -> true
            else -> null
        }

    @Test
    fun `what Android throws does not leave the app's side of its store`() {
        callAll(ReceiveStore::class.java) { AndroidReceiveStore(READY, throwing<ReceiveTables>(it)) }
        callAll(SendStore::class.java) { AndroidSendStore(throwing<SmsTable>(it), READY) }
        callAll(FetchedStore::class.java) { AndroidFetchedStore(READY, throwing<FetchedTables>(it)) }
        callAll(PictureSendStore::class.java) { AndroidPictureSendStore(READY, throwing<FetchedTables>(it)) }
        callAll(PictureStore::class.java) {
            val messages = AndroidReceiveStore(READY, throwing<ReceiveTables>(it))
            AndroidPictureStore(READY, throwing<PictureTables>(it), messages, { 1L }, "own")
        }

        assertTrue("$asked calls of Android", asked > 60)
    }

    /** A disk whose errors quote what was to be written. */
    private class Disk(
        private val trip: Trip,
    ) : SafeFiles() {
        private fun point() =
            try {
                trip.step()
            } catch (quoting: Throwable) {
                throw forced(IOException(MARK_ALL, quoting))
            }

        override fun write(
            file: File,
            text: String,
        ) {
            point()
            super.write(file, text)
        }

        override fun rename(
            from: File,
            to: File,
        ) {
            point()
            super.rename(from, to)
        }

        override fun delete(file: File) {
            point()
            super.delete(file)
        }

        override fun sync(path: File) = point()
    }

    @Test
    fun `an error nothing caught leaves its kind and step on record, and nothing it says`() {
        FAULTS.forEach { fault ->
            val error = runCatching { Step.running("sending") { throw fault() } }.exceptionOrNull()!!
            watch.ownEnd("sending", forced(RuntimeException(MARK_ALL, error)))
        }
    }

    private var runs = 0

    @Test
    fun `what a disk throws does not leave the files of a received message`() {
        val message = HeldMessage.Sms(NewSms(MARK_NUMBER, MARK_OTP, 1, null, null))
        watch.sweep(30) { trip ->
            val here = folder.newFolder("run${runs++}")
            val disk = Disk(trip)
            val reserve =
                ReserveFile(File(here, "reserve"), 4096) {
                    trip.step()
                    it.readBytes()
                }
            watch.leaving("reserve") { reserve.prepare() }
            val held = StoredHeldFiles(File(here, "incoming_hold"), reserve, 1, disk)
            watch.leaving("held files") {
                val id = held.hold(message).orEmpty()
                held.markTried(id)
                held.markAlerted(id, true)
                held.markStored(id)
                held.list().forEach { watch.look("toString: held", it) }
                held.delete(id)
            }
            val floor = FileAlertFloor(File(here, "alert_floor"), { 1L }, disk)
            watch.leaving("floor") { floor.lowerTo(1) }
            val state = StoredAlertStateFile(File(here, "alert_state"), disk)
            watch.leaving("alert state") { state.update { AlertState() } }
            val summary = StoredSummaryFile(File(here, "alert_summary"), disk)
            watch.leaving("summary") { summary.write(SummaryState(listOf(Counted("SMS:1:1", 1, isTold = false)))) }
            val groups = KeyedChatGroups(File(here, "chat_group_key"), disk) { it.run() }
            watch.leaving("group name") { watch.look("group: keyed", groups.of(MARK_NUMBER)) }
            if (!trip.isHit) assertTrue("nothing written", File(here, "alert_summary").isFile)
            watch.after("small files")
            here.deleteRecursively()
        }
    }
}
