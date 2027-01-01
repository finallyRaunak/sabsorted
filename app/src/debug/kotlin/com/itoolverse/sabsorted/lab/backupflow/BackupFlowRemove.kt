// `bkp-remove`, and `bkp-ids`, which lists what the store shows the app.

package com.itoolverse.sabsorted.lab.backupflow

import android.net.Uri
import android.provider.Telephony
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.lab.data.everyRow
import com.itoolverse.sabsorted.removal.RemovalWait

private const val DUE_DAYS_AGO = 31
private const val DAY_MS = 86_400_000L
private const val MILLIS_IN_SECOND = 1_000

/**
 * `bkp-remove` with `ids`, such as `s12,m5`, and `due`. Puts them in the bin, then deletes them for good: by
 * "Delete forever", or, when `due`, as the emptying of the bin after 31 days. One already gone is passed over.
 */
internal suspend fun Call.remove(): Map<String, Any?> {
    val wanted = checkNotNull(args.getString("ids")).split(",").toSet()
    data.sync().onAppOpened()
    val handles =
        everyRow(data)
            .filter { shortOf(it.kind, it.providerId) in wanted }
            .map { MessageHandle(MessageRef(it.kind, it.providerId), it.exactPrint) }
    val removal = entry.removal()
    var stopped: RemovalWait? = null
    if (handles.isNotEmpty()) {
        check(data.decisions().moveToBin(handles).outcome == DecisionOutcome.DONE) { "Not moved to the bin" }
        if (args.getBoolean("due")) {
            check(removal.confirmLimit(BinLimit.DAYS_30)) { "Limit not saved" }
            ageInBin(handles)
            removal.emptyDue()
            stopped = removal.waitsBecause()
        } else {
            stopped = removal.deleteForever(handles).stopped
        }
    }
    val left = idsInStore().count { it.substringBefore(':') in wanted }
    return removeAnswer(left = left, removed = wanted.size - left, stopped = stopped)
}

private fun shortOf(
    kind: MessageKind,
    id: Long,
) = (if (kind == MessageKind.SMS) "s" else "m") + id

private suspend fun Call.ageInBin(handles: List<MessageHandle>) {
    val then = System.currentTimeMillis() - DUE_DAYS_AGO * DAY_MS
    checkNotNull(
        entry.databases().user { user ->
            handles.groupBy { it.ref.kind }.forEach { (kind, ofKind) ->
                user.dao().notesAt(kind, ofKind.map { it.ref.id }).forEach { note ->
                    if (note.binAt != null) user.dao().updateNote(note.copy(binAt = then))
                }
            }
        },
    )
}

/** What the store shows the app, as `s12:1`: each message and its box; a picture message with its type too. */
private fun Call.idsInStore(): List<String> {
    fun read(
        uri: Uri,
        letter: String,
        columns: Array<String>,
    ) = checkNotNull(context.contentResolver.query(uri, columns, null, null, null)).use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val rest = (1 until columns.size).joinToString(":") { cursor.getString(it).orEmpty() }
                add("$letter${cursor.getLong(0)}:$rest")
            }
        }
    }
    return read(Telephony.Sms.CONTENT_URI, "s", arrayOf("_id", "type")) +
        read(Telephony.Mms.CONTENT_URI, "m", arrayOf("_id", "msg_box", "m_type"))
}

internal fun Call.ids(): Map<String, Any?> {
    val began = System.currentTimeMillis() / MILLIS_IN_SECOND
    return mapOf("ids" to idsInStore(), "atSecond" to began)
}
