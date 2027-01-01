// What the person and the phone did that the laws of the long work are held against, and what was seen of it.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupReader
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.xml.XmlSource
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File

/** One message as it is told apart by a person: its kind, its time and its words. */
internal data class Said(
    val kind: MessageKind,
    val dateMs: Long,
    val text: String,
)

internal val StoredMessage.words get() = body.ifEmpty { parts.mapNotNull { it.text }.joinToString("") }

internal val StoredMessage.said get() = Said(ref.kind, dateMs, words)

/** A message a copy holds: no draft, and no picture that is only a notice. */
internal val StoredMessage.isCopied get() = box != MessageBox.DRAFT && notice == null

internal class LongModel(
    private val world: World,
    private val long: LongPhone,
) {
    private val phone = world.phone

    /** How often each thing happened, to see that none never does. */
    val counts = sortedMapOf<String, Int>()

    fun count(name: String) {
        counts.merge(name, 1, Int::plus)
    }

    /** Prints of the messages the person asked to delete for good. */
    val asked = mutableSetOf<String>()

    /** The items of "Delete forever" that were written down: print to the time in the bin. */
    val pending = mutableMapOf<String, Long>()

    /** What the file of the restore begun last holds. Empty before the first. */
    var inFile: Map<Said, Int> = emptyMap()

    /** Tags of rows a restore added, with the sounds they had then. */
    val restored = mutableMapOf<String, Int>()

    // A process that ended between the insert and the row leaves a code that may then ring once: accepted, in
    // docs/data-model.md under Restore.
    fun excuseUnrowed() {
        val rows =
            world.process.databases
                .derivedNow { it.dao().allRows(0, Int.MAX_VALUE) }
                .map { "${it.kind}:${it.providerId}" }
                .toSet()
        restored.keys.retainAll { tag -> tag.substringBeforeLast(':') in rows }
    }

    /** From a restore begun until its file's limit is saved or the person confirms one. */
    var isSuspended = false

    /** The restore under way saves the file's limit once it is done, also where nobody is left to see that. */
    var isLimitComing = false

    /** When each binned message went to the bin, by a clock that is never set. */
    private val binnedAt = mutableMapOf<String, Long>()

    /** The words of every message that was removed at some time, whether or not it came back. */
    val removedOnce = mutableSetOf<String>()

    /** Files damaged on purpose, which need not read whole. */
    val damaged = mutableSetOf<String>()
    private val readWhole = mutableSetOf<String>()

    init {
        phone.onAdded = { kind, id -> holding { added(kind, id) } }
        phone.onRemoved = { holding { removed(it) } }
        phone.onOldCodes = { holding { oldCodesGo() } }
    }

    /** A law broken inside a call of the app, which would catch it as a failure of its own: it ends the step. */
    var broken: Fault? = null
        private set

    fun holding(work: () -> Unit) {
        try {
            work()
        } catch (fault: Fault) {
            broken = broken ?: fault
        }
    }

    fun store(): List<StoredMessage> = StoreMessages(phone).all()

    /** The file's records, or null where no key of ours opens it or it is not whole. */
    fun records(
        bytes: ByteArray,
        isXml: Boolean,
    ): List<BackupRecord>? =
        (listOf<Unlock>(Unlock.None) + long.keys.map { Unlock.Key(it) }).firstNotNullOfOrNull { unlock ->
            try {
                val found = mutableListOf<BackupRecord>()
                val source: RecordSource =
                    if (isXml) {
                        XmlSource({ ByteArrayInputStream(bytes) }, File(phone.folder, "law_xml").apply { mkdirs() })
                    } else {
                        BackupReader().source({ ByteArrayInputStream(bytes) }, unlock)
                    }
                val end = runBlocking { source.each { found += it } }
                found.takeIf { end is ReadEnd.Complete }
            } catch (ignored: BackupFileException) {
                null
            }
        }

    fun saidIn(records: List<BackupRecord>): Map<Said, Int> =
        records
            .mapNotNull { record ->
                when (record) {
                    is BackupRecord.Sms -> {
                        Said(MessageKind.SMS, record.date, record.body)
                    }

                    is BackupRecord.Mms -> {
                        Said(MessageKind.MMS, record.date, record.parts.mapNotNull { it.text }.joinToString(""))
                    }

                    else -> {
                        null
                    }
                }
            }.groupingBy { it }
            .eachCount()

    // Restoring never makes more of a message than its file holds.
    private fun added(
        kind: MessageKind,
        id: Long,
    ) = phone.unmarked {
        val all = store()
        val message = all.firstOrNull { it.ref.kind == kind && it.ref.id == id } ?: return@unmarked
        count("added by a restore")
        val tag = "$kind:$id:${message.dateMs}"
        restored[tag] = phone.android.sounds.count { it == tag }
        val there = all.count { it.isCopied && it.said == message.said }
        val held = inFile[message.said] ?: 0
        val written = world.model.twins[message.said.text] ?: 0
        check(there <= held + written, "9 doubled") { "${message.said.text}: $there on the phone, $held in the file" }
    }

    fun notes(messages: List<StoredMessage>): List<Pair<StoredMessage, MessageDecisionRow>> {
        val found =
            world.process.databases.userNow { user ->
                messages.groupBy { it.ref.kind }.flatMap { (kind, ofKind) ->
                    user.dao().notesAt(kind, ofKind.map { it.ref.id })
                }
            }
        val byRef = found.associateBy { it.kind to it.providerId }
        // A note left at an id that another message has now is not that message's.
        return messages.mapNotNull { message ->
            byRef[message.ref.kind to message.ref.id]
                ?.takeIf { isExactPrintOf(it.exactPrint, message, OwnNumbers()) }
                ?.let { message to it }
        }
    }

    // What a restore still brings has not been seen yet: no code goes to the bin by itself meanwhile.
    private fun oldCodesGo() {
        count("old codes binned")
        check(!isRestoreUnfinished(), "7 old code binned during a restore") { "" }
    }

    fun isRestoreUnfinished() =
        world.process.databases
            .userNow { it.restores().unfinished() }
            .isNotEmpty()

    /** The limit the person confirmed while a restore was unfinished: no file takes its place. */
    var chosenLimit: BinLimit? = null

    // Asked at the very moment the row goes: was it to go?
    private fun removed(message: StoredMessage) =
        phone.unmarked {
            val note = notes(listOf(message)).singleOrNull()?.second
            val what = message.words
            check(note?.binAt != null, "1 removed, not in the bin as itself") { what }
            checkNotNull(note)
            if (note.exactPrint in asked) {
                count("removed by hand")
            } else {
                count("removed by itself")
                removedByItself(note, what)
            }
            gone(what)
        }

    private fun removedByItself(
        note: MessageDecisionRow,
        what: String,
    ) {
        val limit = runBlocking { phone.settings.settings.first() }.binLimit
        val state = runBlocking { phone.phoneState.state.first() }
        val days = limit.days
        check(days != null && state.confirmedBinLimit == limit, "7 removed with no confirmed limit") { what }
        checkNotNull(days)
        val isRestoring =
            world.process.databases
                .userNow { it.restores().unfinished() }
                .isNotEmpty() ||
                state.restoreSuspendsPurge
        check(!isRestoring && !state.isPurgeSuspended, "7 removed while suspended") { what }
        val isSaved = isLimitComing && !isRestoreUnfinished()
        check(!isSuspended || isSaved, "7 removed after a restore with no limit saved") { what }
        checkNotNull(note.binAt)
        check(note.binAt <= phone.now - days * DAY_MS, "1 removed before its time") { what }
        // A clock set ahead makes things due early, which the app cannot tell. Set back and right again it must not.
        val ahead = maxOf(0L, phone.now - phone.trueMs)
        val since = binnedAt[note.exactPrint] ?: phone.trueMs
        check(phone.trueMs - since + ahead + DAY_MS >= days * DAY_MS, "1 removed before its days") {
            "$what: ${(phone.trueMs - since) / DAY_MS} days in the bin"
        }
    }

    /** The message with these words may be gone from now on. */
    fun gone(words: String) {
        removedOnce += words
        world.model.sms
            .filter { it.body == words }
            .forEach { it.isGone = true }
        world.model.notices
            .filter { "m${it.n}." in words }
            .forEach { it.isGone = true }
        world.model.taps
            .filter { it.text == words }
            .forEach { it.isGone = true }
    }

    /** What is in the bin now, noted with the time of a clock that is never set. */
    fun noteBin() {
        val binned = notes(store()).filter { it.second.binAt != null }.map { it.second.exactPrint }.toSet()
        binnedAt.keys.retainAll(binned)
        binned.forEach { binnedAt.putIfAbsent(it, phone.trueMs) }
    }

    /** Each backup called good reads back whole. */
    fun readGood() {
        val records = world.process.databases.userNow { it.backups().all() }
        records.filter { it.verifiedAt != null }.forEach { record ->
            val uri = record.uri ?: return@forEach
            val bytes = long.folder.files[uri]?.bytes ?: return@forEach
            if (uri in damaged || uri in readWhole) return@forEach
            check(records(bytes, isXml = false) != null, "5 good but not whole") { "backup ${record.seq}" }
            readWhole += uri
        }
    }
}

internal const val DAY_MS = 24 * 60 * 60 * 1_000L

internal fun check(
    isKept: Boolean,
    law: String,
    text: () -> String,
) {
    if (!isKept) throw Fault(law, text())
}
