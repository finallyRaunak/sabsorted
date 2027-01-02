// The phone's messages as an XML export asks for them.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.xml.ExportContent
import com.itoolverse.sabsorted.backup.xml.PartBytes
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import java.io.File

/** [spool] is a folder of its own: a backup may run beside an export. One of these for each export. */
class PhoneExportContent(
    store: MessageStore,
    content: ContentStore,
    unsent: UnsentStates,
    ownNumbers: suspend () -> OwnNumbers,
    spool: File,
) : ExportContent {
    private val phone = PhoneContent(store, content, unsent, ownNumbers, spool)

    /** The messages an export is without: those the store never gave, and pictures not downloaded yet. */
    class Without(
        val unreadable: Int,
        val notDownloaded: Int,
    )

    /** Of the last export. */
    var without = Without(0, 0)
        private set

    /** Where the last [count] stopped. */
    private var upTo: HighestIds? = null

    /** A reading of its own, so that it counts what will be written: not what the store holds and never gives. */
    override suspend fun count(): Int? = phone.count()?.also { upTo = it.highest }?.messages

    override suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean {
        val end =
            phone.messages(upTo) { message ->
                each(message.record) { index -> message.parts.firstOrNull { it.index == index }?.open() }
            }
        val done = end as? ContentEnd.Done
        without = Without(done?.unreadable ?: 0, done?.notDownloaded ?: 0)
        return end is ContentEnd.Done
    }
}
