// A picture message is fetched and written, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.messaging.mms.DownloadWorld
import com.itoolverse.sabsorted.messaging.mms.JPEG
import com.itoolverse.sabsorted.messaging.mms.MINUTE
import com.itoolverse.sabsorted.messaging.mms.MmsFiles
import com.itoolverse.sabsorted.messaging.mms.PLACE
import com.itoolverse.sabsorted.messaging.mms.PLAIN
import com.itoolverse.sabsorted.messaging.mms.START_MS
import com.itoolverse.sabsorted.messaging.mms.retrievedMessage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

// The made-up store, files and alerts, which the app's own never throw from: they are failed beneath, in
// Android's tables and on the disk.
private fun isStandIn() =
    isStandInFor("WorldFakes.kt", setOf("insertDraft", "fill", "moveToInbox", "deleteDraft", "deleteNotice")) ||
        isStandInFor("WorldFakes.kt", setOf("write", "delete")) ||
        // The alerts never throw.
        isStandInFor("DownloadWorld.kt", setOf("post", "update", "replace"))

/** The real files over a disk that fails where [trip] says. */
private class OverDisk(
    private val real: MmsFiles,
    private val folder: File,
) : MmsFiles by real {
    var trip: Trip? = null

    private fun <T> over(
        call: String,
        name: String,
        work: () -> T,
    ): T {
        val mend = trip?.let { broken(it, call, File(folder, name)) }
        return try {
            work()
        } finally {
            mend?.invoke()
        }
    }

    override fun read(name: String) = over("read", name) { real.read(name) }

    override fun write(
        name: String,
        bytes: ByteArray,
    ) = over("write", name) { real.write(name, bytes) }

    override fun delete(name: String) = over("delete", name) { real.delete(name) }
}

private val FETCHED =
    retrievedMessage(
        PLAIN to MARK_OTP.toByteArray(),
        JPEG to MARK_ALL.toByteArray(),
        from = MARK_NUMBER,
        subject = "$MARK_TEXT $MARK_NAME",
    )

private fun DownloadWorld.markedNotice(): MessageRef {
    val expires = (START_MS + 24 * 60 * MINUTE) / 1_000
    val notice = Notice("T1", PLACE, MARK_NUMBER, "$MARK_TEXT $MARK_NAME", 1, expires, 100)
    return MessageRef(MessageKind.MMS, pictures.insertNotice(notice, now))
}

class DownloadPrivacyTest {
    @get:Rule
    internal val watch = Watch()

    private fun everyWay(
        name: String,
        atLeast: Int,
        reached: (DownloadWorld) -> Boolean,
        path: (DownloadWorld) -> Unit,
    ) = watch.sweep(atLeast) { trip ->
        var disk: OverDisk? = null
        DownloadWorld({ real, folder -> OverDisk(real, folder).also { disk = it } }).use { phone ->
            val notice = phone.markedNotice()
            phone.meanwhile = { if (!isStandIn()) trip.step() }
            phone.android.beforeCall = { trip.step() }
            phone.tables.beforeCall = { trip.step() }
            disk!!.trip = trip
            watch.always { at ->
                (phone.port.fetches + phone.port.answers).forEach {
                    watch.look("request address: $at", it.address.toUriString())
                    watch.look("file name: $at", it.file)
                }
                phone.port.released.forEach { watch.look("file name: $at", it) }
                phone.work.asked.forEach { (job, request) -> watch.work(at, job, request) }
                watch.alerts(at, phone.alerts.posted + phone.alerts.updated, problems = phone.alerts.problems)
            }
            watch.leaving(name, mayPass = true) {
                phone.fetch(notice)
                path(phone)
            }
            trip.isArmed = false
            if (!trip.isHit) assertTrue("$name did not get there", reached(phone))
            phone.restart()
            phone.now += 20 * MINUTE
            phone.port.boot++
            trip.isArmed = true
            watch.leaving("$name, next start", mayPass = true) { phone.recover() }
            watch.leaving("$name, job", mayPass = true) { phone.job() }
        }
    }

    /** Android's answer, for a fetch that got as far as being asked for. */
    private fun DownloadWorld.fetched(
        bytes: ByteArray?,
        isSent: Boolean = true,
        http: Int = 0,
    ) {
        if (port.fetches.isNotEmpty()) answer(bytes, isSent = isSent, http = http)
    }

    @Test
    fun `fetched and written`() =
        everyWay("fetched", 66, { it.inbox().size == 1 && it.port.answers.size == 1 }) {
            it.fetched(FETCHED)
            if (it.port.answers.isNotEmpty()) it.sent()
        }

    @Test
    fun `a fetch that fails, and one that brings what cannot be read`() {
        everyWay("fetch failed", 31, { it.inbox().isEmpty() && it.rows().size == 1 }) {
            it.fetched(null, isSent = false, http = 500)
        }
        everyWay("fetch unreadable", 38, { it.inbox().isEmpty() && it.rows().size == 1 }) {
            it.fetched(MARK_ALL.toByteArray())
        }
    }

    @Test
    fun `no network`() =
        everyWay("roaming", 28, { it.port.fetches.size == 1 }) {
            it.choices = null
            it.job()
        }
}
