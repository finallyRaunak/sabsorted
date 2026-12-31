// The laws, each with every allowance by the written limit it stands for.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import kotlinx.coroutines.flow.first

private fun check(
    isKept: Boolean,
    law: String,
    text: () -> String,
) {
    if (!isKept) throw Fault(law, text())
}

/** After every step. */
internal fun World.checkStep() {
    look()
    process.errors.firstOrNull()?.let { thrown ->
        val at = thrown.stackTrace.filter { "sabsorted" in it.className }.take(8)
        throw Fault("an error ends the app", "$thrown at $at")
    }
    val seen = Seen(this)
    neverGone(seen)
    oneHandOver()
    silentWhenSaved(seen)
}

private fun World.neverGone(seen: Seen) {
    model.sms.filter { it.isTaken }.groupBy { it.body }.forEach { (body, arrivals) ->
        val kept = seen.rowsOf(body).size + seen.heldOf(body)
        check(kept >= arrivals.size, "1 gone") { "m${arrivals.first().n}: $kept kept of ${arrivals.size}" }
    }
    model.notices.filter { it.isTaken }.forEach { noticed ->
        val isThere =
            seen.inbox.any { it.ref.kind == MessageKind.MMS && ("m${noticed.n}." in it.body) } ||
                noticeRows(noticed.transactionId).isNotEmpty() ||
                seen.heldFiles.any { noticed.isIn(it) } ||
                // The server's answer that it gives no picture, which leaves the notice to the person.
                noticed.isGiven
        check(isThere, "1 gone") { "notice m${noticed.n}" }
    }
}

private fun World.oneHandOver() {
    model.taps.forEach { tap ->
        val times =
            when (tap.way) {
                Way.PICTURE -> phone.pictureSends.count { tap.text in String(it.bytes) }
                else -> phone.radio.handOvers.count { it.parts.joinToString("") == tap.text }
            }
        check(times <= 1 + tap.retries, "3 twice") { "${tap.text} $times times, ${tap.retries} retries" }
    }
}

private fun World.silentWhenSaved(seen: Seen) {
    model.sms.filter { it.mustBeSilent && isStillSilenced(it.sender, it.isCode) }.forEach { sms ->
        val rang = seen.tagsOfBody(sms.body).distinct().filter { it in phone.android.sounds }
        // The same words may have come before the rule did: each of those may have rung.
        val others = model.sms.count { it.body == sms.body && !it.mustBeSilent }
        check(rang.size <= others, "5 rang") { "m${sms.n} from ${sms.sender.takeLast(1)}" }
    }
}

private fun World.isStillSilenced(
    sender: String,
    isCode: Boolean,
) = sender in model.blocked || (sender in model.muted && !isCode)

/** Once everything works again. */
internal fun World.checkEnd() {
    checkStep()
    val seen = Seen(this)
    savedSms(seen)
    alerted(seen)
    notices(seen)
    oneTextPlace(seen)
    nothingWaits(seen)
    everyNoticeAsked(seen)
    noAnswerLeftOpen()
}

private fun World.savedSms(seen: Seen) {
    model.sms.filter { it.isTaken }.groupBy { it.body }.forEach { (body, arrivals) ->
        val rows = seen.rowsOf(body).size
        val held = seen.heldOf(body)
        check(held == 0, "1 left held") { "m${arrivals.first().n}: $held held, $rows rows" }
        // A second row is allowed where a process ended or the store refused while it was being kept.
        // One that the process ended inside before it was taken may have its row all the same.
        val all = model.sms.filter { it.body == body }
        val troubled = all.sumOf { it.deaths + listOf(it.wasRefused, it.isReversed).count { flag -> flag } }
        check(rows <= all.size + troubled, "1 piled") { "m${arrivals.first().n}: $rows rows" }
    }
}

private fun World.alerted(seen: Seen) {
    model.sms.filter { it.isTaken }.forEach { sms ->
        val rows = seen.rowsOf(sms.body)
        val excused =
            sms.sender in model.everBlocked ||
                (!sms.isCode && sms.sender in model.everMuted) ||
                // Seen in the app.
                rows.any { it.isRead }
        if (excused) return@forEach
        val tags = (seen.tagsOfBody(sms.body) + rows.map(seen::tagOf)).toSet()
        val wasHeard = tags.any { it in phone.android.sounds }
        val wasCounted = tags.any { it in model.counted }
        val isShown = tags.any { it in phone.android.everListed }
        if (sms.isCode) {
            // A code given up into the summary of a full tray is seen there and not heard.
            check(wasHeard || (wasCounted && phone.android.limit < 50), "2 code silent") {
                "m${sms.n}: listed=$isShown counted=$wasCounted tags=$tags"
            }
        } else {
            check(wasHeard || isShown || wasCounted, "2 never alerted") { "m${sms.n}: tags=$tags" }
        }
    }
}

private fun World.notices(seen: Seen) {
    model.notices.filter { it.isTaken }.forEach { noticed ->
        if (noticed.sender in model.everBlocked || noticed.sender in model.everMuted) return@forEach
        val messages = seen.inbox.filter { it.ref.kind == MessageKind.MMS && "m${noticed.n}." in it.body }
        if (messages.any { it.isRead }) return@forEach
        val tags = noticed.tags + messages.map(seen::tagOf)
        val isAlerted = tags.any { it in phone.android.everListed || it in model.counted }
        check(isAlerted, "2 notice silent") { "m${noticed.n}: $tags" }
    }
}

private fun World.oneTextPlace(seen: Seen) {
    val drafts = seen.drafts
    val sends = seen.sends
    model.taps.forEach { tap ->
        val inDraft = drafts.sumOf { it.body.split(tap.text).size - 1 }
        val inSend = sends.count { it.body == tap.text }
        val inStore = seen.store.count { it.body == tap.text }
        val handed =
            phone.radio.handOvers.any { it.parts.joinToString("") == tap.text } ||
                phone.pictureSends.any { tap.text in String(it.bytes) }
        val where = "${tap.text} draft=$inDraft send=$inSend store=$inStore handed=$handed deaths=${tap.deaths}"
        // Known limit: a reply given twice after a failure can leave its text twice in the draft.
        val isAnswerCutShort = tap.way in listOf(Way.REPLY, Way.CALL) && !tap.isDone
        check(inDraft <= (if (isAnswerCutShort) 2 else 1) && !(inDraft > 0 && inSend > 0), "4 two places") { where }
        val isSomewhere = inDraft + inSend + inStore > 0 || handed || isKeptElsewhere(tap, sends)
        // A tap that the process ended inside may be lost with the box or the button that held it.
        check(isSomewhere || !tap.isDone || tap.isOverwritten, "4 text gone") { where }
    }
}

private fun World.isKeptElsewhere(
    tap: Tapped,
    sends: List<SendRow>,
): Boolean {
    val isAnswer = tap.way == Way.REPLY || tap.way == Way.CALL
    val isToldLost = isAnswer && (keyOf(tap.chat) in phone.toldLost || null in phone.toldLost)
    // A picture message's text is in the parts of its row, not in the send.
    val isPictureRow =
        tap.way == Way.PICTURE && sends.any { it.kind == MessageKind.MMS && it.chatKey == keyOf(tap.chat) }
    return isToldLost || isPictureRow
}

private fun World.nothingWaits(seen: Seen) {
    val waiting = seen.sends.filter { it.state == SendState.UNDO_WAIT || it.state == SendState.SENDING }
    check(waiting.isEmpty(), "6 send waits") { waiting.joinToString { "${it.kind} ${it.state} ${it.body}" } }
    val downloads =
        seen.downloads.filter {
            it.state == DownloadState.MMS_WAITING || it.state == DownloadState.MMS_DOWNLOADING
        }
    check(downloads.isEmpty(), "6 download waits") { downloads.joinToString { "${it.state}" } }
    val state = process.receive.state.read()
    val lacking =
        model.blocked.map(::keyOf) - state?.blocked.orEmpty() +
            (model.muted.map(::keyOf) - state?.muted.orEmpty())
    check(lacking.isEmpty(), "5 not in the file") { "$lacking" }
}

// A notice that is still only a notice has its download row: it is fetched, waits for the person, or is gone.
private fun World.everyNoticeAsked(seen: Seen) {
    val asked = seen.downloads.map { it.providerId }.toSet()
    model.notices.filter { it.isTaken }.forEach { noticed ->
        val never = noticeRows(noticed.transactionId).mapNotNull { it.number("_id") }.filter { it !in asked }
        check(never.isEmpty(), "6 notice never fetched") { "m${noticed.n}: $never" }
    }
}

// What an ended process left of an answer is kept and told by a later start, and then let go.
private fun World.noAnswerLeftOpen() {
    val open = OpenReplies(phone.folder, phone.files, clock = { phone.now }).all()
    check(open.isEmpty(), "6 answer left open") { "${open.size}" }
}
