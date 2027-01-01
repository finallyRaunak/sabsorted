// The phone's messages as an XML export asks for them.

package com.itoolverse.sabsorted.backup

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.xml.ExportContent
import com.itoolverse.sabsorted.backup.xml.PartBytes
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.store.ContentStore
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import java.io.File

private const val PAGE = 500

/** [spool] is a folder of its own: a backup may run beside an export. */
class PhoneExportContent(
    private val store: MessageStore,
    private val content: ContentStore,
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

    /** Drafts and notices are not given. Zero when the store does not say. */
    override suspend fun count(): Int {
        var count = 0
        for (kind in MessageKind.entries) {
            var after = Long.MIN_VALUE
            do {
                val stubs = (store.stubs(kind, after, PAGE) as? StoreAnswer.Rows)?.value.orEmpty()
                count += stubs.count { it.box != MessageBox.DRAFT }
                after = stubs.maxOfOrNull { it.ref.id } ?: after
            } while (stubs.isNotEmpty())
        }
        val notices = (content.notices() as? StoreAnswer.Rows)?.value.orEmpty()
        return (count - notices.size).coerceAtLeast(0)
    }

    override suspend fun messages(each: suspend (BackupRecord.OfMessage, PartBytes) -> Unit): Boolean {
        val end =
            phone.messages { message ->
                each(message.record) { index -> message.parts.firstOrNull { it.index == index }?.open() }
            }
        val done = end as? ContentEnd.Done
        without = Without(done?.unreadable ?: 0, done?.notDownloaded ?: 0)
        return end is ContentEnd.Done
    }
}
