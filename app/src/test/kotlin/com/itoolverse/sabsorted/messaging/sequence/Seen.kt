// What can be read of the phone at the end of a step, without the app: the store, the held files, the databases.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.DownloadRow
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.receive.HeldMessage

internal class Seen(
    private val world: World,
) {
    private val phone = world.phone
    val store: List<StoredMessage> = StoreMessages(phone).all()
    val inbox = store.filter { it.box == MessageBox.INBOX }
    val heldFiles = world.heldFiles()
    val held: List<HeldMessage> = heldFiles.mapNotNull { it.message }

    fun rowsOf(body: String) = inbox.filter { it.body == body && it.notice == null }

    fun heldOf(body: String) = held.count { it is HeldMessage.Sms && it.sms.body == body }

    fun tagOf(message: StoredMessage) = "${message.ref.kind}:${message.ref.id}:${message.dateMs}"

    /** The tags of every alert that was posted with [body]. */
    fun tagsOfBody(body: String) =
        phone.android.posts
            .filterIsInstance<Posting.Message>()
            .filter { it.alert.body == body }
            .map { it.tag }

    val sends: List<SendRow> get() =
        world.process.databases.userNow { it.sends().unsettled(SendState.entries, emptyList()) }

    val drafts get() = world.process.databases.userNow { it.sends().drafts() }

    val downloads: List<DownloadRow> get() = world.process.databases.userNow { it.downloads().all() }
}
