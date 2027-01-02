// The steps of the long work, and what may happen in the middle of one.

package com.itoolverse.sabsorted.messaging.sequence

import android.content.Intent
import com.itoolverse.sabsorted.backup.file.Unlock
import com.itoolverse.sabsorted.backup.restore.FileToRestore
import com.itoolverse.sabsorted.backup.restore.Looked
import com.itoolverse.sabsorted.backup.restore.RESTORE_WORK
import com.itoolverse.sabsorted.backup.run.RunEnd
import com.itoolverse.sabsorted.backup.run.RunReason
import com.itoolverse.sabsorted.backup.xml.ExportEnd
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.exactPrintOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.settings.BinLimit
import com.itoolverse.sabsorted.data.user.OperationState
import com.itoolverse.sabsorted.data.user.RestoreSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream

private val REMOVING = setOf(Kind.FOREVER, Kind.DAYS, Kind.JOBS, Kind.CONFIRM)

private val RESTORING = setOf(Kind.RESTORE, Kind.IMPORT)

private val LIMITS = listOf(BinLimit.DAYS_7, BinLimit.DAYS_7, BinLimit.DAYS_30, BinLimit.NEVER)

@Suppress("CyclomaticComplexMethod") // One branch for each step of the long work.
internal fun World.longWork(step: Step) {
    val model = checkNotNull(long)
    if (step.b % 3 == 0) meanwhile(step)
    when (step.kind) {
        Kind.BACKUP -> backUp(step)
        Kind.EXPORT -> export()
        Kind.RESTORE -> restore(step, RestoreSource.BACKUP)
        Kind.IMPORT -> restore(step, RestoreSource.XML)
        Kind.RESTORE_TWICE -> restoreTwice(step)
        Kind.STOP_RESTORE -> background { process.long!!.engine.stop() }
        Kind.BIN -> decide(step) { process.data.decisions.moveToBin(listOf(it)) }
        Kind.UNBIN -> takeOut(step)
        Kind.STAR -> decide(step) { process.data.decisions.setStarred(it, step.b % 4 != 0) }
        Kind.ARCHIVE -> archive(step)
        Kind.PIN -> pin(step)
        Kind.FOREVER -> forever(step)
        Kind.DAYS -> days(step)
        Kind.CLOCK_JUMP -> jump(step)
        Kind.CONFIRM -> confirm(step)
        Kind.DAMAGE -> damage(step)
        Kind.OTHER_APP -> otherApp(step)
        Kind.SWITCH -> switch(step)
        Kind.JOBS -> longJobs()
        else -> error("not a step of the long work")
    }
    phone.inside = null
    model.count(step.kind.name)
}

// Something happens at one place in the middle of the work of this step.
@Suppress("CyclomaticComplexMethod") // One branch for each thing that can happen.
private fun World.meanwhile(step: Step) {
    var left = 1 + (step.a + step.b / 3) % 23
    val which =
        when {
            step.kind in REMOVING && step.b % 2 == 0 -> 3
            step.kind in RESTORING && step.a % 5 < 2 -> 6
            else -> step.b / 3 % 6
        }
    // In the work that removes, the person acts between its last looks and the delete.
    val aimed = if (step.kind in REMOVING && step.b % 2 == 0) listOf("forget", "delete")[step.a % 2] else null
    phone.long!!.removing = null
    phone.inside = { place ->
        if (if (aimed == null) --left == 0 else place == aimed) {
            phone.inside = null
            note("  meanwhile at $place: $which")
            long!!.count("meanwhile $which")
            long!!.holding {
                when (which) {
                    0, 1 -> arrivesInside(step)
                    2 -> otherApp(step)
                    3 -> takeOut(step, isInside = true)
                    4 -> process.launchNow { this.long!!.engine.stop() }
                    6 -> confirm(step, isInside = true)
                    else -> decide(step, isInside = true) { process.data.decisions.setStarred(it, true) }
                }
            }
        }
    }
}

// A message is delivered while the long work holds whatever it holds: its alert is out when the delivery returns.
private fun World.arrivesInside(step: Step) {
    if (!phone.role) return
    val sms = nextSms(Step(Kind.SMS, step.a, step.b / 7, 0))
    sms.mustBeSilent = isSilenced(sms.sender, sms.isCode)
    sms.wasRefused = phone.tables.refuses
    noteRules(sms, sms.sender)
    model.sms += sms
    note("  arrives m${sms.n} meanwhile")
    sms.toDeliver = false
    sms.deliveredAt = phone.now
    val before = tagsNow(sms)
    sms.deaths++
    process.receiver.deliver(incoming(sms.sender, sms.sentAt, sms.parts), process.receive.inHand.take())
    if (phone.isDead) return
    sms.deaths--
    sms.isTaken = true
    smsAlertedAtOnce(sms, tagsNow(sms) - before)
}

private fun World.pick(
    step: Step,
    from: List<StoredMessage>,
) = from.getOrNull(step.a % maxOf(1, from.size))

private fun handle(message: StoredMessage) = MessageHandle(message.ref, exactPrintOf(message, OwnNumbers()))

private fun World.copied() = long!!.store().filter { it.isCopied }.sortedBy { it.said.toString() }

private fun World.binned() = long!!.notes(copied()).filter { it.second.binAt != null }.map { it.first }

private fun World.decide(
    step: Step,
    isInside: Boolean = false,
    act: suspend (MessageHandle) -> Unit,
) {
    val message = pick(step, copied()) ?: return
    note("  ${step.kind} on ${message.words.takeLast(6)}")
    val handle = handle(message)
    if (isInside) process.launchNow { act(handle) } else background { act(handle) }
}

private fun World.takeOut(
    step: Step,
    isInside: Boolean = false,
) {
    val removing = phone.long!!.removing.takeIf { isInside }
    val message = binned().firstOrNull { it.ref == removing } ?: pick(step, binned()) ?: return
    note("  taken out ${message.words.takeLast(6)}")
    long!!.count("taken out of the bin")
    val work: suspend Process.() -> Unit = { data.decisions.takeOutOfBin(listOf(handle(message))) }
    if (isInside) process.launchNow(work) else background(work)
}

private fun World.archive(step: Step) {
    val chat = keyOf(SENDERS[step.a % SENDERS.size])
    background { data.decisions.setArchived(chat, step.b % 4 > 1) }
}

private fun World.pin(step: Step) {
    val chat = keyOf(SENDERS[step.a % SENDERS.size])
    background { data.decisions.setPinned(chat, step.b % 4 != 0) }
}

private fun World.forever(step: Step) {
    val all = binned()
    val some = all.drop(step.a % maxOf(1, all.size)).take(1 + step.b % 3)
    if (some.isEmpty()) return
    note("  delete forever ${some.map { it.words.takeLast(6) }}")
    val handles = some.map { handle(it) }
    handles.forEach { long!!.asked += it.exactPrint }
    val model = long!!
    background {
        val end = process.long!!.removal.deleteForever(handles)
        model.count("delete forever ended removed=${end.removed > 0} waiting=${end.waiting > 0} stopped=${end.stopped}")
    }
    noteAsked()
}

// What was written down to be deleted: it is to be gone in the end, whatever ends the process.
private fun World.noteAsked() {
    process.databases
        .userNow { it.removals().all() }
        .filterNot { it.isAutomatic }
        .forEach { item -> item.binAt?.let { long!!.pending[item.exactPrint] = it } }
}

private fun World.days(step: Step) {
    val days = listOf(1, 8, 8, 31, 31)[step.a % 5]
    note("  $days days pass")
    // Now and then the person has looked at the bin first, which confirms the limit.
    if (step.b % 4 == 1) confirm(step)
    phone.passes(days * DAY_MS)
    entry { passes(0) }
    background { process.long!!.removal.weekly() }
}

private fun World.jump(step: Step) {
    // A database that hangs for days is no case: the change of time would wait behind it and never be noted.
    phone.user.release()
    phone.derived.release()
    entry { }
    val by = listOf(-40, -8, -2, 2, 8)[step.a % 5] * DAY_MS
    // Mostly a clock that was wrong is put right again.
    val next = if (phone.now != phone.trueMs && step.b % 3 != 0) phone.trueMs - phone.now else by
    phone.now += next
    note("  clock jumps by ${next / DAY_MS} days")
    background { events.on(Intent.ACTION_TIME_CHANGED, null) }
    open()
}

private fun World.confirm(
    step: Step,
    isInside: Boolean = false,
) {
    val limit = LIMITS[step.a % LIMITS.size]
    val model = long!!
    val act: suspend Process.() -> Unit = {
        val isDuringRestore = model.isRestoreUnfinished()
        model.chosenLimit = null
        if (long!!.removal.confirmLimit(limit)) {
            model.isSuspended = false
            if (isDuringRestore) {
                model.chosenLimit = limit
                model.count("limit confirmed during a restore")
            }
        }
    }
    if (isInside) {
        process.launchNow(act)
        return
    }
    background(act)
    // Ended after it was saved and before anyone could be told.
    if (phone.isDead) {
        val state = runBlocking { phone.phoneState.state.first() }
        if (state.confirmedBinLimit == limit && !state.restoreSuspendsPurge) model.isSuspended = false
    }
}

@Suppress("ReturnCount") // Each early answer has no file to look at.
private fun World.backUp(step: Step) {
    val model = long!!
    val reason = listOf(RunReason.ASKED, RunReason.ASKED, RunReason.WEEKLY, RunReason.OVERDUE)[step.a % 4]
    if (step.b % 11 == 1) phone.long!!.spoilNextWrite = true
    val before = copied().map { it.said }
    var end: RunEnd? = null
    background { end = process.long!!.runner.run(reason) }
    phone.long!!.spoilNextWrite = false
    val ended = end ?: return
    model.count("backup ${(ended as? RunEnd.Failed)?.problem ?: ended}")
    if (ended != RunEnd.Done) return
    val record = process.databases.userNow { it.backups().all() }.last { it.verifiedAt != null }
    val bytes =
        phone.long!!
            .folder.files[record.uri]
            ?.bytes ?: return
    val found = model.records(bytes, isXml = false) ?: return
    val held = model.saidIn(found)
    // Every message that was there when it began and still is at its end.
    val stayed = copied().map { it.said }.groupingBy { it }.eachCount()
    before.groupingBy { it }.eachCount().forEach { (said, times) ->
        val due = minOf(times, stayed[said] ?: 0)
        check((held[said] ?: 0) >= due, "5 backup lacks a message") { "${said.text}: ${held[said]} of $due" }
    }
}

private fun World.export() {
    val out = ByteArrayOutputStream()
    var end: ExportEnd? = null
    background { end = process.long!!.export.write(out) }
    if (end !is ExportEnd.Done) return
    val exports = phone.long!!.exports
    exports["xml:${exports.size + 1}"] = out.toByteArray()
    long!!.count("exported")
}

// The newest file most of the time, and now and then an older one.
private fun World.chosen(
    step: Step,
    source: RestoreSource,
): Pair<String, ByteArray>? {
    val files =
        if (source == RestoreSource.XML) {
            phone.long!!.exports.toList()
        } else {
            phone.long!!
                .folder.files
                .map { it.key to it.value.bytes }
        }
    return files.getOrNull(if (step.a % 3 == 0) step.a / 3 % maxOf(1, files.size) else files.size - 1)
}

/** True when a restore was begun. */
@Suppress("CyclomaticComplexMethod") // One restore from the choice of the file to what is asked of it.
private fun World.restore(
    step: Step,
    source: RestoreSource,
    chosen: Pair<String, ByteArray>? = chosen(step, source),
): Boolean {
    val model = long!!
    val (uri, bytes) = chosen ?: return false
    val file = FileToRestore(source, uri)
    val kept = Kept(this)
    var isBegun = false
    var wasSuspended = model.isSuspended
    val withSettings = step.a % 2 == 0
    background {
        val engine = process.long!!.engine
        var looked = engine.look(file, Unlock.None)
        phone.long!!.keys.forEach { key ->
            if (looked !is Looked.Ready) looked = engine.look(file, Unlock.Key(key))
        }
        val ready = looked
        if (ready !is Looked.Ready) {
            model.count("restore not begun ${(ready as? Looked.Unable)?.problem ?: "refused"}")
            return@background
        }
        val records = model.records(bytes, source == RestoreSource.XML)
        // A damaged one gives what it still holds.
        val ofThis = if (records != null) model.saidIn(records) else model.inFile + anyNumber(copied())
        // Where this one is not begun, an unfinished one goes on with its own file.
        model.inFile = if (model.isRestoreUnfinished()) model.inFile.most(ofThis) else ofThis
        wasSuspended = model.isSuspended
        model.isSuspended = true
        model.isLimitComing = source == RestoreSource.BACKUP && withSettings && !ready.isDamaged
        model.chosenLimit = null
        isBegun = engine.begin(ready, withSettings, messagesOnly = ready.isDamaged)
        if (!isBegun) {
            model.isSuspended = wasSuspended
            return@background
        }
        // Again: this one may have been held up, and the person's confirmation come in between.
        model.chosenLimit = null
        model.inFile = ofThis
        model.count("restore begun $source damaged=${ready.isDamaged}")
        engine.goOn()
        val state = engine.progress.first()
        model.count("restore ended ${state.state} ${state.problem ?: ""}")
        // The file's own limit was saved with it.
        if (state.state == OperationState.DONE && model.isLimitComing) model.isSuspended = false
    }
    // Ended, or held up, inside the beginning with no restore written down: nothing was begun.
    if (!isBegun && process.databases.userNow { it.restores().unfinished() }.isEmpty()) {
        model.isSuspended = wasSuspended
    }
    if (isBegun || phone.isDead) kept.check()
    return isBegun
}

private fun Map<Said, Int>.most(other: Map<Said, Int>) =
    (keys + other.keys).associateWith { maxOf(this[it] ?: 0, other[it] ?: 0) }

private fun anyNumber(messages: List<StoredMessage>) = messages.associate { it.said to Int.MAX_VALUE }

// The same file again, with nothing done in between, changes nothing.
@Suppress("ReturnCount") // Each early answer has no second run to compare.
private fun World.restoreTwice(step: Step) {
    if (step.die > 0 || step.b % 3 == 0) return
    val chosen = chosen(step, RestoreSource.BACKUP) ?: return
    if (!isWell() || !restore(step, RestoreSource.BACKUP, chosen) || !isRestored()) return
    val once = everything()
    if (!restore(step, RestoreSource.BACKUP, chosen) || !isRestored()) return
    long!!.count("restored twice")
    val twice = everything()
    val changed = (twice - once.toSet()) + (once - twice.toSet())
    check(once == twice, "9 a second restore changed something") { "$changed" }
}

private fun World.isRestored(): Boolean {
    val progress =
        runBlocking {
            process.long!!
                .engine.progress
                .first()
        }
    return progress.state == OperationState.DONE
}

private fun World.everything(): List<String> {
    val all = long!!.store()
    val messages = all.map { "${it.ref.kind} ${it.box} ${it.said}" }.sorted()
    val notes =
        long.notes(all).map { (message, note) ->
            "${message.said} star=${note.starredAt != null} bin=${note.binAt != null} " +
                "archive=${note.archivedAt != null}"
        }
    val rules =
        process.databases.userNow { user ->
            user
                .dao()
                .senderRules()
                .filter { it.removedAt == null }
                .map { "${it.list} ${it.senderKey}" } +
                user.dao().allChatDecisions().map { "${it.chatKey} pin=${it.pinnedAt != null}" }
        }
    return messages + notes.sorted() + rules.sorted()
}

private fun World.damage(step: Step) {
    val files =
        phone.long!!
            .folder.files
            .toList()
    val (uri, file) = files.getOrNull(step.a % maxOf(1, files.size)) ?: return
    if (file.bytes.isEmpty()) return
    val at = step.b * 7919 % file.bytes.size
    file.bytes =
        if (step.b % 2 == 0) file.bytes.copyOf(at) else file.bytes.copyOf().also { it[at]++ }
    long!!.damaged += uri
}

private fun World.otherApp(step: Step) {
    if (step.b % 5 == 4) return otherAppDeletes(step)
    val all = long!!.store().filter { it.isCopied && it.ref.kind == MessageKind.SMS }
    val message = pick(step, all.sortedBy { it.said.toString() }) ?: return
    val row = phone.tables.query("SELECT * FROM sms WHERE _id=${message.ref.id}").single()
    val values =
        arrayOf(
            "address" to row.text("address"),
            "body" to message.body,
            "date" to message.dateMs,
            "type" to row.number("type"),
            "read" to 1,
            "seen" to 1,
            "creator" to "other.app",
        )
    if (step.b % 2 == 0) {
        note("  another app writes m${message.ref.id} again")
        model.twins.merge(message.body, 1, Int::plus)
        phone.tables.addSms(*values)
    } else {
        note("  another app deletes ${message.words.takeLast(6)} and its id is used again")
        long.gone(message.words)
        phone.tables.remove(MessageKind.SMS, message.ref.id)
        val other = "made-up other $MARKER ${++model.made}."
        phone.tables.addSms(*values, "_id" to message.ref.id, "body" to other, "date" to phone.now)
    }
}

// A message of any kind goes, and nothing takes its place.
private fun World.otherAppDeletes(step: Step) {
    val all = long!!.store().filter { it.isCopied }.sortedBy { it.said.toString() }
    // A picture message where there is one, as little else takes one off the phone.
    val message = pick(step, all.filter { it.ref.kind == MessageKind.MMS }.ifEmpty { all }) ?: return
    note("  another app deletes ${message.words.takeLast(6)}")
    long!!.gone(message.words)
    phone.tables.removeWhole(message.ref.kind, message.ref.id)
}

private fun World.switch(step: Step) {
    val which = step.a % 6
    background {
        val backups = process.long!!.backups
        when (which) {
            0 -> backups.setPassphrase("made-up passphrase ${step.b}".toCharArray(), null)
            1 -> backups.removePassphrase()
            2 -> backups.turnOff()
            3, 4 -> backups.turnOn()
            else -> phone.settings.update { it.copy(deleteOldCodes = !it.deleteOldCodes) }
        }
    }
}

// Android runs what waits: the restore job, a further try of a backup, and the weekly ones.
internal fun World.longJobs() {
    if (phone.work.jobs.containsKey(RESTORE_WORK)) {
        val waiting = phone.work.jobs[RESTORE_WORK]
        if (background { process.long!!.engine.goOn() } && phone.work.jobs[RESTORE_WORK] === waiting) {
            phone.work.jobs -= RESTORE_WORK
        }
    }
    val scheduler = phone.long!!.scheduler
    if (scheduler.again > 0 && background { process.long!!.runner.run(RunReason.AGAIN) }) scheduler.again = 0
    background { process.long!!.removal.weekly() }
}

internal fun World.isLongWaiting(): Boolean =
    process.databases.userNow { user ->
        user.removals().unfinished().any { it.state == OperationState.RUNNING }
    } || phone.work.jobs.containsKey(RESTORE_WORK)
