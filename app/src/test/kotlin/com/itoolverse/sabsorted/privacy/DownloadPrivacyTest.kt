// A picture message is fetched and written, with each part of it failing in turn.

package com.itoolverse.sabsorted.privacy

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Notice
import com.itoolverse.sabsorted.messaging.mms.DownloadWorld
import com.itoolverse.sabsorted.messaging.mms.JPEG
import com.itoolverse.sabsorted.messaging.mms.MINUTE
import com.itoolverse.sabsorted.messaging.mms.PLACE
import com.itoolverse.sabsorted.messaging.mms.PLAIN
import com.itoolverse.sabsorted.messaging.mms.START_MS
import com.itoolverse.sabsorted.messaging.mms.retrievedMessage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** user.db, and the fetched files. */
private fun mayHold(file: String) =
    if (file.startsWith("user.db") || file.startsWith("mms/")) EVERY_MARK else emptySet()

private fun isStandIn() =
    isStandInFor("WorldFakes.kt", setOf("insertDraft", "fill", "moveToInbox", "deleteDraft", "deleteNotice")) ||
        isStandInFor("WorldFakes.kt", setOf("write", "delete")) ||
        // The alerts never throw.
        isStandInFor("DownloadWorld.kt", setOf("post", "update", "replace"))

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

    private var written = 0

    private fun look(
        path: String,
        phone: DownloadWorld,
    ) {
        (phone.port.fetches + phone.port.answers).forEach {
            watch.look("request address: $path", it.address.toUriString())
            watch.look("file name: $path", it.file)
        }
        phone.port.released.forEach { watch.look("file name: $path", it) }
        watch.work(path, phone.work.name.orEmpty(), phone.work.request)
        watch.files(path, phone.userFolder, ::mayHold)
        watch.alerts(path, phone.alerts.posted + phone.alerts.updated, problems = phone.alerts.problems)
    }

    private fun everyWay(
        name: String,
        path: (DownloadWorld) -> Unit,
    ) = sweep { trip ->
        DownloadWorld().use { phone ->
            val notice = phone.markedNotice()
            phone.meanwhile = { if (!isStandIn()) trip.step() }
            watch.leaving(name) {
                phone.fetch(notice)
                path(phone)
            }
            trip.isArmed = false
            look(name, phone)
            written += phone.inbox().size
            phone.restart()
            phone.now += 20 * MINUTE
            phone.port.boot++
            trip.isArmed = true
            watch.leaving("$name, next start") { phone.recover() }
            watch.leaving("$name, job") { phone.job() }
            trip.isArmed = false
            look("$name, next start", phone)
        }
    }

    @Test
    fun `fetched and written`() {
        everyWay("fetched") {
            it.answer(FETCHED)
            it.sent()
        }
        assertTrue("never written", written > 0)
    }

    @Test
    fun `a fetch that fails, and one that brings what cannot be read`() {
        everyWay("fetch failed") { it.answer(null, isSent = false, http = 500) }
        everyWay("fetch unreadable") { it.answer(MARK_ALL.toByteArray()) }
    }

    @Test
    fun `no network`() =
        everyWay("roaming") {
            it.choices = null
            it.job()
        }
}
