// The laws, each with every allowance by the written limit it stands for.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.user.DownloadState
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.messaging.send.OpenReplies
import kotlinx.coroutines.flow.first

/** After every step. */
internal fun World.checkStep() {
    // First, as what broke inside a call also shows in what is looked at below.
    long?.broken?.let { throw it }
    look()
    phone.errors.firstOrNull()?.let { thrown ->
        val at = thrown.stackTrace.filter { "sabsorted" in it.className }.take(8)
        throw Fault("an error ends the app", "$thrown at $at")
    }
    val seen = Seen(this)
    neverGone(seen)
    oneHandOver()
    silentWhenSaved(seen)
    soundsOnce(seen)
    long?.let { longLaws() }
}

private fun World.neverGone(seen: Seen) {
    model.sms.filter { it.isTaken && !it.isGone }.groupBy { it.body }.forEach { (body, arrivals) ->
        val kept = seen.rowsOf(body).size + seen.heldOf(body)
        check(kept >= arrivals.size, "1 gone") { "m${arrivals.first().n}: $kept kept of ${arrivals.size}" }
    }
    model.notices.filter { it.isTaken && !it.isGone }.forEach { noticed ->
        val isThere =
            seen.inbox.any { it.ref.kind == MessageKind.MMS && ("m${noticed.n}." in it.body) } ||
                noticeRows(noticed.transactionId).isNotEmpty() ||
                seen.heldFiles.any { noticed.isIn(it) }
        check(isThere, "1 gone") { "notice m${noticed.n}" }
    }
}

private fun World.oneHandOver() {
    model.taps.forEach { tap ->
        val times = timesGone(tap)
        check(times <= 1 + tap.retries, "3 twice") { "${tap.text} $times times, ${tap.retries} retries" }
        // SEND-5: what waited when the person left goes only if they ask again.
        check(!tap.isLeft || tap.retries > 0 || times == 0, "3 sent after leaving") { tap.text }
        // SEND-8: once a success of it is here, "Try again" makes no second request.
        val goneAt = tap.goneAt?.takeIf { tap.goneIn === process }
        check(goneAt == null || times <= goneAt, "3 sent again after success") { "${tap.text} $times after $goneAt" }
    }
}

// SENDER rules, ALERT-3: what a rule in force keeps quiet never sounds. A lift takes the arrival out of this.
private fun World.silentWhenSaved(seen: Seen) {
    model.sms.filter { it.mustBeSilent }.forEach { sms ->
        // distinct: a re-post of one alert is one sound of it.
        val rang = seen.tagsOfBody(sms.body).distinct().filter { it in phone.android.sounds }
        // The same words may have come before the rule did: each of those may have rung.
        val others = model.sms.count { it.body == sms.body && !it.mustBeSilent }
        check(rang.size <= others, "5 rang") { "m${sms.n} from ${sms.sender.takeLast(1)}" }
    }
    model.notices.filter { it.mustBeSilent }.forEach { noticed ->
        val rang = noticed.tags.filter { it in phone.android.sounds }
        check(rang.isEmpty(), "5 rang") { "notice m${noticed.n} from ${noticed.sender.takeLast(1)}" }
    }
}

// RECV-9: once more after an end, where the app cannot tell that it sounded. A tray cleared by a restart of the
// phone is such an end.
private fun World.soundsOnce(seen: Seen) {
    model.sms.groupBy { it.body }.filter { it.value.size == 1 }.forEach { (body, arrivals) ->
        // Under the tag it was held by and under its row's it is one message.
        val tags = seen.tagsOfBody(body).toSet() + arrivals.first().heldTags
        val times = phone.android.sounds.count { it in tags }
        // Android gives the SMS app its delivery before it announces; the other way round, which only this test
        // makes, the delivery knows nothing of the announcement and may ring once more.
        // Exactly one more: for a delivery after its announcement, and for the case of [storeWorksAgain].
        val isExtra = arrivals.first().run { isReversed || isQuietedWhileHeld }
        val allowed = 1 + model.deaths + (phone.boot - 1) + (if (isExtra) 1 else 0)
        check(times <= allowed, "5 sounds twice") { "m${arrivals.first().n}: $tags $times times" }
    }
}

/** Once everything works again. */
internal fun World.checkEnd() {
    checkStep()
    val seen = Seen(this)
    savedSms(seen)
    // DATA-11: once all works, every message has its row.
    checkSorted(seen.inbox.map { it.ref }, "at the end")
    alerted(seen)
    notices(seen)
    oneTextPlace(seen)
    nothingWaits(seen)
    everyNoticeAsked(seen)
    noAnswerLeftOpen()
    long?.let { longEndLaws() }
}

private fun World.savedSms(seen: Seen) {
    model.sms.filter { it.isTaken }.groupBy { it.body }.forEach { (body, arrivals) ->
        val rows = seen.rowsOf(body).size
        val held = seen.heldOf(body)
        // Deleted, and perhaps brought back by a restore: only that it did not pile up is asked.
        val isGone = arrivals.any { it.isGone }
        check(isGone || held == 0, "1 left held") { "m${arrivals.first().n}: $held held, $rows rows" }
        // A second row is allowed where a process ended or the store refused while it was being kept.
        // One that the process ended inside before it was taken may have its row all the same.
        val all = model.sms.filter { it.body == body }
        val troubled = all.sumOf { it.deaths + listOf(it.wasRefused, it.isReversed).count { flag -> flag } }
        val twins = model.twins[body] ?: 0
        check(rows <= all.size + troubled + twins, "1 piled") { "m${arrivals.first().n}: $rows rows" }
    }
}

// RECV-4, RECV-6, ALERT-4, ALERT-7: every message not under a rule and not read has sounded, or is counted.
private fun World.alerted(seen: Seen) {
    model.sms.filter { it.isTaken && !it.isGone }.forEach { sms ->
        val rows = seen.rowsOf(sms.body)
        val excused =
            sms.mayBeBlocked ||
                (!sms.isCode && sms.mayBeQuiet) ||
                // Seen in the app.
                rows.any { it.isRead }
        if (excused) return@forEach
        val tags = (seen.tagsOfBody(sms.body) + rows.map(seen::tagOf)).toSet() + sms.heldTags
        val isHeard = tags.any { isHeardOf(it, sms.isCode) }
        // RECV-4: the same message given twice has one alert, and the second of two may be only shown.
        val isRepeat = model.sms.count { it.body == sms.body } > 1
        val isThere = isHeard || (!sms.isCode && isRepeat && tags.any { it in phone.android.everListed })
        check(isThere, if (sms.isCode) "2 code silent" else "2 never alerted") { "m${sms.n}: tags=$tags" }
    }
}

private fun World.notices(seen: Seen) {
    model.notices.filter { it.isTaken && !it.isGone }.forEach { noticed ->
        val messages = seen.inbox.filter { it.ref.kind == MessageKind.MMS && "m${noticed.n}." in it.body }
        // A good answer ends in the message; a later refusal leaves at least the notice (docs/data-model.md).
        val isLeft = noticed.isRefused && noticeRows(noticed.transactionId).isNotEmpty()
        val isLost = noticed.isGiven && !isLeft && messages.isEmpty()
        check(!isLost, "1 picture lost") { "m${noticed.n}" }
        if (noticed.mayBeBlocked || noticed.mayBeQuiet || messages.any { it.isRead }) return@forEach
        val tags = noticed.tags + messages.map(seen::tagOf)
        check(tags.any { isHeardOf(it) }, "2 notice silent") { "m${noticed.n}: $tags" }
    }
}

private fun World.oneTextPlace(seen: Seen) {
    // Each "your answer is lost" alert speaks for one answer: of its chat, or of none it could name.
    val told = phone.toldLost.toMutableList()
    val drafts = seen.drafts
    val sends = seen.sends
    model.taps.filterNot { it.isGone }.forEach { tap ->
        val inDraft = drafts.sumOf { it.body.split(tap.text).size - 1 }
        val inSend = sends.count { it.body == tap.text }
        val inStore = seen.store.count { it.body == tap.text }
        val handed =
            phone.radio.handOvers.any { it.parts.joinToString("") == tap.text } ||
                phone.pictureSends.any { tap.text in String(it.bytes) }
        val where = "${tap.text} draft=$inDraft send=$inSend store=$inStore handed=$handed deaths=${tap.deaths}"
        // Known limit: a reply given twice after a failure can leave its text twice in the draft.
        val isAnswerCutShort = tap.way in listOf(Way.REPLY, Way.CALL) && !tap.isDone
        val isOnce = inDraft <= (if (isAnswerCutShort) 2 else 1) && inSend <= 1 && !(inDraft > 0 && inSend > 0)
        check(isOnce || isKnownDouble(tap, drafts, sends, handed), "4 two places") { where }
        val isSomewhere =
            inDraft + inSend + inStore > 0 || handed || isPictureRow(tap, sends) || isToldLost(tap, told)
        // A tap that the process ended inside may be lost with the box or the button that held it.
        check(isSomewhere || !tap.isDone || tap.isOverwritten, "4 text gone") { where }
    }
}

// Takes the alert that speaks for this tap, so that it speaks for no other.
private fun World.isToldLost(
    tap: Tapped,
    told: MutableList<String?>,
): Boolean {
    val isAnswer = tap.way == Way.REPLY || tap.way == Way.CALL
    return isAnswer && tap.isDone && !tap.isOverwritten && (told.remove(keyOf(tap.chat)) || told.remove(null))
}

// A picture message's text is in the parts of its row, not in the send.
private fun isPictureRow(
    tap: Tapped,
    sends: List<SendRow>,
) = tap.way == Way.PICTURE && sends.any { it.kind == MessageKind.MMS && it.chatKey == keyOf(tap.chat) }

private fun World.nothingWaits(seen: Seen) {
    val waiting = seen.sends.filter { it.state == SendState.UNDO_WAIT || it.state == SendState.SENDING }
    check(waiting.isEmpty(), "6 send waits") { waiting.joinToString { "${it.kind} ${it.state} ${it.body}" } }
    val downloads =
        seen.downloads.filter {
            it.state == DownloadState.MMS_WAITING || it.state == DownloadState.MMS_DOWNLOADING
        }
    check(downloads.isEmpty(), "6 download waits") { downloads.joinToString { "${it.state}" } }
    fileIsTheRules()
}

// DATA-17, the alert snapshot: it holds every saved rule and none that was lifted.
private fun World.fileIsTheRules() {
    val state = process.receive.state.read()
    val inFile =
        mapOf(
            Mark.BLOCKED to state?.blocked,
            Mark.MUTED to state?.muted,
            Mark.TRUSTED to state?.trusted,
            Mark.SPAM to state?.spam,
        )
    Mark.entries.forEach { mark ->
        val held = inFile[mark].orEmpty()
        val lacking = model.saved.getValue(mark).map(::keyOf) - held
        check(lacking.isEmpty(), "5 not in the file") { "$mark $lacking" }
        val left =
            held -
                model.maybe
                    .getValue(mark)
                    .map(::keyOf)
                    .toSet()
        check(left.isEmpty(), "5 lifted but in the file") { "$mark $left" }
    }
}

// A notice that is still only a notice has its download row: it is fetched, waits for the person, or is gone.
private fun World.everyNoticeAsked(seen: Seen) {
    val asked = seen.downloads.map { it.providerId }.toSet()
    model.notices.filter { it.isTaken && !it.isGone }.forEach { noticed ->
        val never = noticeRows(noticed.transactionId).mapNotNull { it.number("_id") }.filter { it !in asked }
        check(never.isEmpty(), "6 notice never fetched") { "m${noticed.n}: $never" }
    }
}

// What an ended process left of an answer is kept and told by a later start, and then let go.
private fun World.noAnswerLeftOpen() {
    val open = OpenReplies(phone.folder, phone.files, clock = { phone.now }).all()
    check(open.isEmpty(), "6 answer left open") { "${open.size}" }
}
