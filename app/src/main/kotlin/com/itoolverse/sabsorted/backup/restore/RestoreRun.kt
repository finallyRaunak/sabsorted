// One run of a restore, from wherever the one before ended (DATA-31). Nothing of it is taken on trust from that
// run: the file is gone through again and the phone is asked again what it has.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.ReadEnd
import com.itoolverse.sabsorted.backup.file.RecordSource
import com.itoolverse.sabsorted.data.db.requireUser
import com.itoolverse.sabsorted.data.decisions.PAGE
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.settings.SETTINGS_FIELDS
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.RestoreSource
import com.itoolverse.sabsorted.data.user.RestoreStateRow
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

    val skipped get() = (end as? ReadEnd.Complete)?.skipped ?: (end as ReadEnd.Damaged).skipped

    var leftOutParts = 0
}

/**
 * Reads [source] once: pairs every message of it with the phone's, and notes its choices. The phone has been
 * read already. [xmlKeeps] for an XML file.
 */
internal suspend fun goThrough(
    source: RecordSource,
    phone: RestorePhone,
    scratch: Scratch,
    own: OwnNumbers,
    xmlKeeps: ((String) -> String)?,
): Pair<Pairing, Gone> {
    val choices = FileChoices()
    var recipe: Int? = null
    var leftOut = 0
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
                private var taken = 0

                override suspend fun message(message: FileMessage) {
                    if (taken++ % PAGE == 0 && !phone.hasRoom()) throw Halt(RestoreProblem.STORAGE_FULL)
                    leftOut += message.leftOut.size + message.moreLeftOut
                    pairing().take(message)
                }
            },
        )
    val end =
        source.each { record ->
            when (record) {
                is BackupRecord.Manifest -> recipe = record.recipe
                is BackupRecord.MessageNote -> noteChoice(scratch, record)
                else -> choices.take(record)
            }
            assembler.take(record)
        }
    val paired = pairing()
    if (end is ReadEnd.Damaged) paired.keepFirst(end.afterMessages)
    paired.finish()
    return paired to Gone(choices, end, recipe).also { it.leftOutParts = leftOut }
}

/** What one run reports as it goes. */
internal interface RunReport {
    fun isStopped(): Boolean

    fun counted(
        toAdd: Int,
        merged: Merged,
    )

    fun unknownChoices(count: Int)

    fun added(
        added: Int,
        skipped: Int,
    )
}

internal class RestoreRun(
    private val phone: RestorePhone,
    private val data: RestoreData,
    private val host: RestoreHost,
    private val report: RunReport,
) {
    suspend fun run(
        state: RestoreStateRow,
        source: RecordSource,
        scratch: Scratch,
    ) {
        // Only the file the person agreed to.
        if (idText(source.id) != state.headerHash) throw Halt(RestoreProblem.FILE_UNREADABLE)
        val own = phone.ownNumbers()
        val keeps = host.xmlKeeps.takeIf { state.source == RestoreSource.XML }
        val (pairing, gone) = goThrough(source, phone, scratch, own, keeps)
        if (gone.isDamaged && !state.messagesOnly) throw Halt(RestoreProblem.FILE_BROKEN)
        val takesChoices = !state.messagesOnly && !gone.isDamaged
        // Rules first, so that what is added is placed by them as it arrives.
        val merged = if (takesChoices) ruleMerge().merge(gone.choices) else Merged()
        report.counted(pairing.toAdd(), merged)
        add(state, source, pairing, own, gone)
        markUnsent(pairing, phone, data)
        if (takesChoices) {
            data.unmatched()
            applyChoices(source, pairing, scratch, own, gone)
            data.unmatched()
            if (state.withSettings) applySettings(gone.choices.settings)
        }
        data.rebuild.run()
        host.refreshAlerts()
    }

    private fun ruleMerge() = RuleMerge(phone.store, data.databases, data.writer, data.rebuild, data.lock, data.catchUp)

    private suspend fun add(
        state: RestoreStateRow,
        source: RecordSource,
        pairing: Pairing,
        own: OwnNumbers,
        gone: Gone,
    ) {
        val adding =
            Adding(
                phone.store,
                phone.adding,
                data.databases,
                data.writer,
                phone.access,
                own,
                phone::hasRoom,
                AddingRun(
                    state.operationId,
                    pairing,
                    isStopped = report::isStopped,
                    onAdded = report::added,
                ),
            )
        val assembler = Assembler(adding)
        val end =
            source.each { record ->
                if (report.isStopped()) throw Halt(RestoreProblem.ENDED)
                assembler.take(record)
            }
        adding.end()
        if ((end is ReadEnd.Damaged) != gone.isDamaged) throw Halt(RestoreProblem.FILE_UNREADABLE)
        data.databases.requireUser { it.restores().setSkipped(state.operationId, adding.skipped) }
    }

    private suspend fun applyChoices(
        source: RecordSource,
        pairing: Pairing,
        scratch: Scratch,
        own: OwnNumbers,
        gone: Gone,
    ) {
        val choices =
            MessageChoices(phone.store, data.databases, data.lock, data.catchUp, phone.clock, own)
        val waiting = mutableListOf<BackupRecord.MessageNote>()

        suspend fun apply() {
            if (report.isStopped()) throw Halt(RestoreProblem.ENDED)
            choices.apply(waiting, pairing, scratch, gone.recipe)
            waiting.clear()
        }
        val end =
            source.each { record ->
                if (record is BackupRecord.MessageNote) waiting += record
                if (waiting.size >= PAGE) apply()
            }
        if (end !is ReadEnd.Complete) throw Halt(RestoreProblem.FILE_UNREADABLE)
        apply()
        report.unknownChoices(choices.unknown)
    }

    // A phone that cannot save them keeps its own, and removal from the bin stays suspended.
    private suspend fun applySettings(values: Map<String, String>) {
        val allowed = values.filterKeys(SETTINGS_FROM_A_FILE::contains)
        // Each value is offered as every type the settings are kept as; a field takes the one it is.
        val typed =
            listOf<(String) -> Any?>(
                { it },
                { it.toIntOrNull() },
                { it.toBooleanStrictOrNull() },
                { text -> text.split(',').filter(String::isNotEmpty).toSet() },
            )
        val isSaved =
            allowed.isNotEmpty() &&
                data.settings.update { current ->
                    typed.fold(current) { settings, type ->
                        val stored = allowed.mapNotNull { (name, text) -> type(text)?.let { name to it } }.toMap()
                        SETTINGS_FIELDS.fold(settings) { state, field -> field.read(state, stored) }
                    }
                }
        // The person counted on the file's limit for the bin, and it is not there.
        if (!isSaved) data.phoneState.update { it.copy(purgeSuspended = true, confirmedBinLimit = null) }
    }
}
