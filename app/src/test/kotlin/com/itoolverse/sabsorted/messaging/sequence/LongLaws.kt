// The laws of backup, restore, import and removal.

@file:Suppress("MatchingDeclarationName") // The laws of the long work, and what one of them remembers.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.isExactPrintOf
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.settings.UsageConsent
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SpamRuleType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File

/** What the person can see or has chosen, before a restore: none of it is taken back by one. */
internal class Kept(
    private val world: World,
) {
    private val showing = showingNow()
    private val stars = starsNow()
    private val pins = pinsNow()
    private val trusted = listed(SenderList.TRUSTED)
    private val blocked = listed(SenderList.BLOCKED)
    private val acts = world.long!!.counts.toMap()

    // Rows of now, of that very message, which no act of the person hides.
    private fun showingNow(): Map<Said, Int> =
        with(world) {
            val rows =
                process.databases
                    .derivedNow { it.dao().allRows(0, Int.MAX_VALUE) }
                    .filter { it.placement == MessagePlace.INBOX }
                    .associateBy { it.kind to it.providerId }
            val all = long!!.store().filter { it.isCopied }
            val hidden =
                long
                    .notes(all)
                    .filter { it.second.binAt != null || it.second.archivedAt != null }
                    .map { it.first.ref }
                    .toSet()
            all
                .filter { message ->
                    val row = rows[message.ref.kind to message.ref.id]
                    row != null && message.ref !in hidden &&
                        isExactPrintOf(row.exactPrint, message, OwnNumbers())
                }.groupingBy { it.said }
                .eachCount()
        }

    private fun starsNow(): Set<Said> =
        with(world) {
            long!!
                .notes(long.store())
                .filter { it.second.starredAt != null }
                .map { it.first.said }
                .toSet()
        }

    private fun pinsNow(): Set<String> =
        world.process.databases
            .userNow { it.dao().allChatDecisions() }
            .filter { it.pinnedAt != null }
            .map { it.chatKey }
            .toSet()

    private fun listed(list: SenderList): Set<String> =
        world.process.databases
            .userNow { it.dao().senderRules() }
            .filter { it.list == list && it.removedAt == null }
            .map { it.senderKey }
            .toSet()

    fun check() {
        world.syncRules()
        // Something the person or another app did in the middle may have hidden or removed it.
        val since = world.long!!.counts
        if (CHANGERS.any { since[it] != acts[it] }) return
        val blockedByFile = listed(SenderList.BLOCKED) - blocked
        val store =
            world.long
                .store()
                .groupingBy { it.said }
                .eachCount()
        val now = showingNow()
        val senders =
            world.long.store().associate { message ->
                message.said to message.parties.map { keyOf(it.address) }.toSet()
            }
        showing.forEach { (said, times) ->
            if (senders[said].orEmpty().any { it in blockedByFile }) return@forEach
            // Two that are the same cannot be told apart, so a choice of the file may fall on either. One that was
            // removed and came back is new to the phone, and takes what the file holds of it.
            if (said.text in world.model.twins || said.text in world.long.removedOnce) return@forEach
            val due = minOf(times, store[said] ?: 0)
            check((now[said] ?: 0) >= due, "4 hidden by a restore") { said.text }
        }
        val lost = stars.filter { it in store } - starsNow()
        check(lost.isEmpty(), "4 a star taken back") { "${lost.map { it.text }}" }
        check((pins - pinsNow()).isEmpty(), "4 a pin taken back") { "${pins - pinsNow()}" }
        val distrusted = trusted - listed(SenderList.TRUSTED) - blockedByFile
        check(distrusted.isEmpty(), "4 trust taken back") { "$distrusted" }
    }

    private companion object {
        /** What a step in the middle of a restore does that changes what shows. */
        val CHANGERS = listOf("meanwhile 2", "meanwhile 3", "meanwhile 5")
    }
}

// A restore brings the lists of its file: from now on they are the person's.
internal fun World.syncRules() {
    val rules = process.databases.userNow { it.dao().senderRules() }.filter { it.removedAt == null }
    val spam =
        process.databases
            .userNow { it.dao().spamRules() }
            .filter { it.removedAt == null && it.ruleType == SpamRuleType.SENDER }
            .map { it.value }
    val held =
        Mark.entries.associateWith { mark ->
            SENDERS.filter { sender ->
                val key = keyOf(sender)
                if (mark == Mark.SPAM) key in spam else rules.any { it.senderKey == key && it.list.name == mark.name }
            }
        }
    Mark.entries.forEach { mark ->
        val fromFile = held.getValue(mark) - model.maybe.getValue(mark)
        model.maybe.getValue(mark) += fromFile
        model.saved.getValue(mark) += fromFile
    }
}

/** After every step. */
internal fun World.longLaws() {
    val long = checkNotNull(long)
    syncRules()
    long.noteBin()
    long.chosenLimit?.let { chosen ->
        val set = runBlocking { phone.settings.settings.first() }.binLimit
        check(set == chosen, "7 the file's limit written over the person's") { "$set for $chosen" }
    }
    long.readGood()
    val sounds =
        phone.android.sounds
            .groupingBy { it }
            .eachCount()
    long.restored.forEach { (tag, before) ->
        check((sounds[tag] ?: 0) == before, "3 a restored message rang") { tag }
    }
    val texts = model.taps.map { it.text }
    phone.radio.handOvers.forEach { handOver ->
        val text = handOver.parts.joinToString("")
        check(text in texts, "3 sent what the person did not write") { text }
    }
    val state = runBlocking { phone.phoneState.state.first() }
    check(!state.appLock && state.usageConsent == UsageConsent.NOT_ASKED, "7 consent or lock turned on") { "" }
    noMarker()
}

private fun ByteArray.holds(text: String) = String(this, Charsets.ISO_8859_1).contains(text)

// Nothing that leaves the databases in the clear holds a word of a message.
private fun World.noMarker() {
    val long = phone.long!!
    long.folder.files.values.forEach { file ->
        check(MARKER !in file.name && !file.bytes.holds(MARKER), "8 marker in a backup") { "a file" }
    }
    val told = "${long.notes.counts.value} ${phone.work.jobs.keys} ${phone.errors}"
    check(MARKER !in told, "8 marker told") { told }
    listOf("restore", "backup_notes", "ends").forEach { name ->
        File(phone.folder, name).walk().filter { it.isFile && it.name.endsWith(".db") }.forEach {
            check(!it.readBytes().holds(MARKER), "8 marker in a working file") { it.name }
        }
    }
}

/** Once everything has gone on. */
internal fun World.longEndLaws() {
    val long = checkNotNull(long)
    val drafts =
        phone.tables.query("SELECT _id FROM pdu WHERE msg_box=3 AND tr_id LIKE 'restore-%'")
    check(drafts.isEmpty(), "6 a restore draft left") { "${drafts.size}" }
    val running =
        process.databases.userNow { user ->
            (user.restores().unfinished() + user.removals().unfinished() + listOfNotNull(user.backups().operation()))
                .filter { it.state == OperationState.RUNNING }
                .map { it.type }
        }
    check(running.isEmpty(), "6 an operation still running") { "$running" }
    val left =
        listOf("restore", "backup_spool", "export_spool").flatMap { name ->
            File(phone.folder, name)
                .walk()
                .filter { it.isFile }
                .map { "$name/${it.name}" }
                .toList()
        }
    check(left.isEmpty(), "6 a working file left") { "$left" }
    val good =
        process.databases
            .userNow { it.backups().all() }
            .filter { it.verifiedAt != null }
            .map { it.uri }
    val other =
        phone.long!!
            .folder.files.keys
            // A file damaged after it was called good is no longer taken for ours, and is left where it is.
            .filter { it !in good && it !in long.damaged }
    check(other.isEmpty(), "6 an unfinished backup file left") {
        "$other of ${process.databases.userNow { db ->
            db.backups().all().map { "${it.seq} ${it.uri} ${it.verifiedAt != null}" }
        }}" +
            " files ${phone.long!!.folder.files.map { "${it.key} ${it.value.name} ${it.value.bytes.size}" }}"
    }
    // What was to be deleted, and is still in the bin as it was, is deleted by now.
    long.notes(long.store()).forEach { (message, note) ->
        val isDue = note.binAt != null && long.pending[note.exactPrint] == note.binAt
        check(!isDue, "6 not deleted in the end") { message.words }
    }
}
