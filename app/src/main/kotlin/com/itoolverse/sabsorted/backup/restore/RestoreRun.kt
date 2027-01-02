// One run of a restore, from wherever the one before ended (DATA-31). Nothing of it is taken on trust from that
// run: the file is gone through again and the phone is asked again what it has.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.backup.file.SkipReason
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.settings.SETTINGS_FIELDS
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.RestoreStateRow
import com.itoolverse.sabsorted.messaging.receive.readOrNull
import java.util.Locale

internal fun idText(id: ByteArray): String = id.joinToString("") { "%02x".format(Locale.ROOT, it) }

// The settings a file may bring. Anything else stays as it is on this phone, whatever a file says: consent,
// the app lock, the backup's key and folder, and where the person is in the app.
private val SETTINGS_FROM_A_FILE =
    setOf(
        "theme",
        "colour",
        "language",
        "swipe_right",
        "swipe_left",
        "category_order",
        "hidden_categories",
        "show_tags",
        "copy_codes_automatically",
        "copy_codes_while_locked",
        "copy_button_in_alerts",
        "delete_old_codes",
        "undo_time",
        "delivery_reports",
        "signature_on",
        "signature",
        "new_chat_sim",
        "sound_when_sent",
        "download_pictures",
        "download_while_roaming",
        "group_sending",
        "picture_size_limit_kb",
        "bin_limit",
        "hide_on_lock_screen",
        "block_screenshots",
        "hide_amounts",
        "weekly_backup",
        "backup_copy_reminder",
    )

/** What going through a file once found. */
internal class Gone(
    val choices: FileChoices,
    val end: ReadEnd,
    val recipe: Int?,
) {
    val isDamaged get() = end is ReadEnd.Damaged

    val skipped: Map<SkipReason, Int>
        get() {
            val told = (end as? ReadEnd.Complete)?.skipped ?: (end as ReadEnd.Damaged).skipped
            if (tooLong == 0) return told
            return told + (SkipReason.OVER_LIMIT to (told[SkipReason.OVER_LIMIT] ?: 0) + tooLong)
        }

    var leftOutParts = 0

    /** Whether the whole of this file has been restored before, its choices too. */
    var isKnown = false

    /** SMS whose body is too long to be read back from Android's store. None of them is added. */
    var tooLong = 0
}

/**
 * Reads [source] once: pairs every message of it with the phone's, and notes its choices. The phone has been
 * read already. [xmlKeeps] for an XML file.
 */
@Suppress("LongParameterList") // Each is one thing the reading goes by.
internal suspend fun goThrough(
    source: RecordSource,
    phone: RestorePhone,
    scratch: Scratch,
    own: OwnNumbers,
    xmlKeeps: ((String) -> String)?,
    /** Throws where the run is to end. */
    go: () -> Unit = {},
): Pair<Pairing, Gone> {
    val choices = FileChoices()
    var recipe: Int? = null
    var leftOut = 0
    var tooLong = 0
    val room = RoomCheck(phone)
    var pairing: Pairing? = null

    suspend fun pairing() =
        pairing ?: Pairing(phone.store, scratch, PairingRules(own, phone.formatter, xmlKeeps, recipe))
            .also {
                it.readPhone()
                pairing = it
            }
    val assembler =
        Assembler(
            object : PartsTaker {
                override suspend fun message(message: FileMessage) {
                    go()
                    // One added would not be read back, and would be added again at every restore.
                    if (message.isTooLong) {
                        tooLong++
                        return
                    }
                    leftOut += message.leftOut.size + message.moreLeftOut
                    pairing().take(message)
                }
            },
        )
    val end =
        source.each { record ->
            room.before(record)
            when (record) {
                is BackupRecord.Manifest -> recipe = record.recipe
                is BackupRecord.MessageNote -> noteChoice(scratch, record)
                else -> choices.take(record)
            }
            assembler.take(record)
        }
    val paired = pairing()
    // Those too long were never noted, and are not among the first.
    if (end is ReadEnd.Damaged) paired.keepFirst(end.afterMessages - tooLong)
    paired.finish()
    return paired to
        Gone(choices, end, recipe).also {
            it.leftOutParts = leftOut
            it.tooLong = tooLong
        }
}

/** Of the file's messages: [toAdd] were not on the phone at first, and [added] of those are on it now. */
internal class Counted(
    val toAdd: Int,
    val added: Int,
    val alreadyHere: Int,
    /** Records passed over. */
    val skipped: Int,
)

/** What one run reports as it goes. */
internal interface RunReport {
    fun isStopped(): Boolean

    fun counted(
        counted: Counted,
        merged: Merged,
        blockedSenders: Int,
    )

    fun unknownChoices(count: Int)

    fun added(
        added: Int,
        refused: Int,
    )
}

internal class RestoreRun(
    private val phone: RestorePhone,
    private val data: RestoreData,
    private val host: RestoreHost,
    private val report: RunReport,
) {
    /** Returns what became of the file's settings, and the bin limit to remove by once this is marked done. */
    suspend fun run(
        state: RestoreStateRow,
        source: RecordSource,
        scratch: Scratch,
    ): SettingsApplied {
        // So that no note stays on an id whose message is gone, and may be given to one that is added.
        val passed = data.lightPass()
        if (passed == PassEnd.FAILED && phone.store.highestIds() is StoreAnswer.Rows) {
            throw Halt(RestoreProblem.DATA_UNAVAILABLE)
        }
        ensure(passed)
        val own = phone.ownNumbers()
        val keeps = host.xmlKeeps.takeIf { state.source == RestoreSource.XML }
        val (pairing, gone) = goThrough(source, phone, scratch, own, keeps, ::go)
        if (gone.isDamaged && !state.messagesOnly) throw Halt(RestoreProblem.FILE_BROKEN)
        val takesChoices = !state.messagesOnly && !gone.isDamaged
        go()
        // Rules first, so that what is added is placed by them as it arrives.
        val merged =
            if (takesChoices) RuleMerge(phone, data).merge(gone.choices, state.operationId) else Merged()
        val blocked = data.databases.requireUser { it.restores().state(state.operationId)?.blockedSenders } ?: 0
        val counted = countedBefore(state, pairing, gone)
        report.counted(counted, merged, blocked)
        go()
        val adding =
            AddingRun(
                state.operationId,
                pairing,
                isStopped = report::isStopped,
                onAdded = report::added,
                tooLong = gone.tooLong,
                addedBefore = counted.added,
            )
        unchanged { settle(counted, adding, add(source, own, gone, adding)) }
        var settings = SettingsApplied(isSaved = true, limit = null)
        if (takesChoices) {
            go()
            writeMissingRows(phone, data)
            ensure(data.unmatched())
            gone.isKnown = data.databases.requireUser { it.restores().timesDone(state.headerHash) } > 0
            unchanged { applyChoices(source, pairing, scratch, own, gone) }
            ensure(data.unmatched())
            go()
            if (state.withSettings) settings = applySettings(data, gone.choices.settings)
        }
        go()
        ensure(data.rebuild())
        host.refreshAlerts()
        return settings
    }

    // Written before the first message is added, and then kept. What was added before is taken from the phone as
    // it is now, as a run may have ended before it saved its count.
    private suspend fun countedBefore(
        state: RestoreStateRow,
        pairing: Pairing,
        gone: Gone,
    ): Counted {
        val here = pairing.inFile() - pairing.toAdd()
        val alreadyHere = state.alreadyHere ?: here
        val added = (here - alreadyHere).coerceAtLeast(0)
        data.databases.requireUser {
            it.restores().setAlreadyHere(state.operationId, here)
            it.restores().setAdded(state.operationId, added)
        }
        return Counted(pairing.inFile() - alreadyHere, added, alreadyHere, gone.skipped.values.sum())
    }

    private fun go() {
        if (report.isStopped()) throw Halt(RestoreProblem.ENDED)
    }

    private fun ensure(end: PassEnd) {
        if (end == PassEnd.NO_ACCESS) throw Halt(RestoreProblem.NO_ROLE)
        if (end != PassEnd.CLEAN) throw Halt(RestoreProblem.STORE_UNREADABLE)
    }

    // The file has been gone through once: one found broken now has been changed since.
    private suspend fun unchanged(work: suspend () -> Unit) {
        try {
            work()
        } catch (refused: BackupFileException) {
            if (refused.problem != FileProblem.DAMAGED) throw refused
            throw Halt(RestoreProblem.FILE_UNREADABLE)
        }
    }

    private suspend fun add(
        source: RecordSource,
        own: OwnNumbers,
        gone: Gone,
        run: AddingRun,
    ): Adding {
        val adding = Adding(phone, data, own, run)
        do {
            val assembler = Assembler(adding)
            val end =
                source.each { record ->
                    go()
                    assembler.take(record)
                }
            adding.end()
            if ((end is ReadEnd.Damaged) != gone.isDamaged) throw Halt(RestoreProblem.FILE_UNREADABLE)
        } while (adding.tryRefusedAgain())
        return adding
    }

    // All that were meant are there now but those refused, whatever was counted on the way.
    private suspend fun settle(
        counted: Counted,
        run: AddingRun,
        adding: Adding,
    ) {
        val added = (counted.toAdd - adding.refused).coerceAtLeast(0)
        data.databases.requireUser {
            it.restores().setSkipped(run.operationId, adding.skipped)
            it.restores().setAdded(run.operationId, added)
        }
        report.added(added, adding.refused)
    }

    private suspend fun applyChoices(
        source: RecordSource,
        pairing: Pairing,
        scratch: Scratch,
        own: OwnNumbers,
        gone: Gone,
    ) {
        val choices =
            MessageChoices(phone.store, data.databases, data.lock, data.catchUp, phone.clock, own, gone.isKnown)
        val batch = NoteBatch()

        suspend fun apply() {
            go()
            if (!phone.hasRoom(batch.chars)) throw Halt(RestoreProblem.STORAGE_FULL)
            choices.apply(batch.notes, pairing, scratch, gone.recipe)
            batch.clear()
        }
        val end =
            source.each { record ->
                if (record is BackupRecord.MessageNote && batch.add(record)) apply()
            }
        if (end !is ReadEnd.Complete) throw Halt(RestoreProblem.FILE_UNREADABLE)
        apply()
        report.unknownChoices(choices.unknown + gone.choices.dropped)
    }
}

/** Whether the settings asked for are saved, and the file's bin limit where it was among them. */
internal class SettingsApplied(
    val isSaved: Boolean,
    val limit: BinLimit?,
)

// The file's limit counts only where it was there and saved. Removal from the bin is suspended until then.
internal suspend fun applySettings(
    data: RestoreData,
    values: Map<String, String>,
): SettingsApplied {
    val isLimitTheirs = hasPersonChosen(data)
    val allowed =
        values.filterKeys { it in SETTINGS_FROM_A_FILE && !(isLimitTheirs && it == "bin_limit") }
    if (allowed.isEmpty()) return SettingsApplied(isSaved = true, limit = null)
    // Each value is offered as every type the settings are kept as; a field takes the one it is.
    val typed =
        listOf<(String) -> Any?>(
            { it },
            { it.toIntOrNull() },
            { it.toBooleanStrictOrNull() },
            { text -> text.split(',').filter(String::isNotEmpty).toSet() },
        )
    val isSaved =
        data.settings.update { current ->
            // A file with no picture limit follows the network, as the phone it came from did.
            val from = current.copy(pictureSizeLimitKb = null)
            val theirs =
                typed.fold(from) { settings, type ->
                    val stored = allowed.mapNotNull { (name, text) -> type(text)?.let { name to it } }.toMap()
                    SETTINGS_FIELDS.fold(settings) { state, field -> field.read(state, stored) }
                }
            // A restore may switch the weekly backup off, never on.
            theirs.copy(weeklyBackup = current.weeklyBackup && theirs.weeklyBackup)
        }
    val limit = allowed["bin_limit"]?.let { named<BinLimit>(it) }
    return SettingsApplied(isSaved, limit.takeIf { isSaved })
}

// The restore emptied the confirmed limit as it began: one there now was confirmed by the person since. Where that
// cannot be told, it is taken to be so.
private suspend fun hasPersonChosen(data: RestoreData): Boolean {
    val phone = data.phoneState.readOrNull() ?: return true
    return phone.confirmedBinLimit != null
}
