// What reaches the phone from outside: messages, notices, pictures and the results of what was sent.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.messaging.fake.MmsCall
import com.itoolverse.sabsorted.messaging.mms.Bytes
import com.itoolverse.sabsorted.messaging.mms.MmsResult
import com.itoolverse.sabsorted.messaging.mms.PLAIN
import com.itoolverse.sabsorted.messaging.mms.notice
import com.itoolverse.sabsorted.messaging.mms.refusal
import com.itoolverse.sabsorted.messaging.mms.retrievedMessage
import com.itoolverse.sabsorted.messaging.send.RESULT_ACCEPTED
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import java.io.File

private const val FAILED_CODE = 1
private const val NO_SERVICE = 4
private const val ANNOUNCED_WITHIN_MS = 9 * 60_000L

// The next message: now and then the last one over again, its words and its sender the same.
internal fun World.nextSms(step: Step): Arrived {
    val last = model.sms.lastOrNull()?.takeIf { step.a % 9 == 0 && phone.role }
    val n = ++model.made
    val isCode = last?.isCode ?: (step.b % 3 == 0)
    val mark = if (long != null) "$MARKER " else ""
    val body =
        last?.body
            ?: if (isCode) {
                "${100_000 + n} is your OTP for login. Do not share it. ${mark}m$n."
            } else {
                "made-up line ${mark}m$n."
            }
    val parts = if (step.a % 4 == 0) body.chunked(body.length / 2 + 1) else listOf(body)
    return Arrived(n, last?.sender ?: SENDERS[step.a % SENDERS.size], body, phone.now - 500, parts, isCode)
}

internal fun World.smsArrives(step: Step) {
    val sms = nextSms(step)
    if (!phone.role) {
        // The other app has it, and saves it.
        phone.tables.addSms("address" to sms.sender, "body" to sms.body, "date" to phone.now, "creator" to "other.app")
        return
    }
    sms.mustBeSilent = isSilenced(sms.sender, sms.isCode)
    sms.wasRefused = phone.tables.refuses
    noteRules(sms, sms.sender)
    model.sms += sms
    note("  arrives m${sms.n} from ${sms.sender.takeLast(1)} code=${sms.isCode} parts=${sms.parts.size}")
    when (step.b % 8) {
        0 -> sms.toDeliver = true
        1 -> secondAnnouncement(sms)
        else -> firstDelivery(sms).also { if (step.b % 8 > 3) secondAnnouncement(sms) }
    }
}

// Held to what the alerts had been told: by the file, by the process that saved it, or by a later start.
internal fun World.isSilenced(
    sender: String,
    isCode: Boolean,
): Boolean {
    val state = process.receive.state.read()

    // A change that only quiets reaches the database first: a process that ends between leaves the file as it was.
    fun holds(
        mark: Mark,
        inFile: Set<String>?,
    ) = sender in model.saved.getValue(mark) &&
        (
            keyOf(sender) in inFile.orEmpty() ||
                model.savedAtDeath["$mark $sender"] == model.deaths ||
                "$mark $sender" in model.sure
        )
    if (holds(Mark.BLOCKED, state?.blocked)) return true
    val isSpam = holds(Mark.SPAM, state?.spam) && sender !in model.maybe.getValue(Mark.TRUSTED)
    return !isCode && (holds(Mark.MUTED, state?.muted) || isSpam)
}

/** Takes down what may keep [sender] quiet at this moment. */
internal fun World.noteRules(
    arrival: Excused,
    sender: String,
) {
    fun may(mark: Mark) = sender in model.maybe.getValue(mark)
    if (may(Mark.BLOCKED)) arrival.mayBeBlocked = true
    // SENDER rules: trust outweighs a spam mark, so it excuses nothing of a sender whose trust stands.
    val isSpam = may(Mark.SPAM) && sender !in model.saved.getValue(Mark.TRUSTED)
    if (may(Mark.MUTED) || isSpam) arrival.mayBeQuiet = true
}

internal fun World.firstDelivery(sms: Arrived) {
    if (!sms.toDeliver || sms.isGone) return
    sms.toDeliver = false
    // Android hands it to whichever app has the role by then.
    if (!phone.role) return
    if (!sms.toAnnounce) sms.isReversed = true
    sms.deliveredAt = phone.now
    noteRules(sms, sms.sender)
    val before = Seen(this).rowsOf(sms.body).map { it.ref }.toSet()
    val tagsBefore = tagsNow(sms)
    val isDone = deliver(sms)
    if (isDone) sms.isTaken = true else sms.deaths++
    if (isDone) smsAlertedAtOnce(sms, tagsNow(sms) - tagsBefore)
    smsSortedAtOnce(sms, before)
}

internal fun World.secondAnnouncement(sms: Arrived) {
    if (!sms.toAnnounce || sms.isGone) return
    sms.toAnnounce = false
    // Android announces to every app as soon as the SMS app has had it, far within the time that is looked back.
    val isLongAfter = !sms.toDeliver && phone.now - sms.deliveredAt > ANNOUNCED_WITHIN_MS
    // Without the role the app that has it saves the message.
    if (isLongAfter || !phone.role) return
    noteRules(sms, sms.sender)
    val tagsBefore = tagsNow(sms)
    val isDone = announce(sms)
    if (isDone) sms.isTaken = true else sms.deaths++
    // What the announcement saved, it alerts: where the delivery died or has not come.
    if (isDone) smsAlertedAtOnce(sms, tagsNow(sms) - tagsBefore)
}

internal fun World.lateAnnouncement(step: Step) {
    val waiting = model.sms.filter { it.toDeliver || it.toAnnounce }
    if (waiting.isEmpty()) return
    val sms = waiting[step.a % waiting.size]
    note("  announced late m${sms.n}")
    if (sms.toDeliver && (step.b % 2 == 0 || !sms.toAnnounce)) firstDelivery(sms) else secondAnnouncement(sms)
}

internal fun World.noticeArrives(step: Step) {
    if (!phone.role) return
    val again = model.notices.lastOrNull()?.takeIf { step.a % 7 == 0 }
    if (again != null) {
        note("  notice m${again.n} again")
        return push(again)
    }
    val n = ++model.made
    val sender = SENDERS[step.a % SENDERS.size]
    val noticed = Noticed(n, sender, "T$n", noticeBytes("T$n", sender, "http://mmsc.invalid/$n"))
    noticed.mustBeSilent = isSilenced(sender, false)
    noteRules(noticed, sender)
    model.notices += noticed
    note("  notice m$n from ${sender.takeLast(1)}")
    push(noticed)
}

private fun World.push(noticed: Noticed) {
    // Pushed again, a notice saved while nothing could ask for it waits for the next start or the job.
    val before = noticeRows(noticed.transactionId).mapNotNull { it.number("_id") }.toSet()
    val isFirst = before.isEmpty() && heldFiles().none { noticed.isIn(it) }
    noteRules(noticed, noticed.sender)
    val lived =
        entry {
            receiver.notice({ receiveNotices }, noticed.bytes, 1, receive.inHand.take())
        }
    if (lived) noticed.isTaken = true
    if (lived && isFirst) noticeAlertedAtOnce(noticed)
    if (lived) noticeAskedAtOnce(noticed, before)
}

internal fun World.answerFetch(
    step: Step,
    mustGive: Boolean = false,
) {
    val open =
        phone.mms.fetches.indices
            .filter { it !in model.answeredFetches }
    if (open.isEmpty()) return answerAcknowledge(step)
    val index = if (mustGive) open.first() else open[step.a % open.size]
    val call: MmsCall = phone.mms.fetches[index]
    model.answeredFetches += index
    val noticed = model.notices.firstOrNull { call.location.endsWith("/${it.n}") } ?: return
    val how = if (mustGive) 0 else step.b % 5
    val bytes =
        when (how) {
            0, 1 -> retrievedMessage(PLAIN to "made-up picture m${noticed.n}.".toByteArray(), from = noticed.sender)
            2 -> refusal()
            else -> null
        }
    if (how == 2) noticed.isRefused = true
    note("  fetch of m${noticed.n} answered $how")
    val file = File(phone.folder, "mms/${call.file}")
    background {
        bytes?.let(file::writeBytes)
        if (how <= 1) noticed.isGiven = true
        send.downloader.result(call.address, MmsResult(isSent = how != 3, httpStatus = if (how == 4) 404 else 0))
    }
    // An answer to an earlier fetch of the same notice may rightly be let go by.
    val isLast = phone.mms.fetches.indexOfLast { it.location == call.location } == index
    if (how <= 1 && isLast) pictureDoneAtOnce(noticed)
}

private fun World.answerAcknowledge(step: Step) {
    val call = phone.mms.answers.lastOrNull() ?: return
    background { send.downloader.result(call.address, MmsResult(step.a % 2 == 0)) }
}

private fun codeOf(choice: Int) =
    when (choice % 8) {
        0 -> FAILED_CODE
        1 -> NO_SERVICE
        else -> RESULT_ACCEPTED
    }

internal fun World.smsResult(step: Step) {
    val handOvers = phone.radio.handOvers
    if (handOvers.isEmpty()) return
    val handOver = handOvers[step.a % handOvers.size]
    val addresses: List<ResultAddress> = handOver.sent
    val code = codeOf(step.b)
    note("  result $code")
    background { addresses.forEach { send.sender.result(it, code, null) } }
    if (step.b % 5 == 0) {
        background { handOver.delivered.orEmpty().forEach { send.sender.delivery(it, 0) } }
    }
}

internal fun World.pictureResult(step: Step) {
    val given = phone.pictureSends
    if (given.isEmpty()) return
    val address = given[step.a % given.size].address
    val code = codeOf(step.b)
    note("  picture result $code")
    background { send.sender.result(address, code, null) }
}

/** A notification of a picture message, as the network pushes it. */
private fun noticeBytes(
    transactionId: String,
    sender: String,
    location: String,
): ByteArray {
    val from = "$sender/TYPE=PLMN"
    return Bytes()
        .raw(0x8C, 0x82, 0x98)
        .text(transactionId)
        .raw(0x8D, 0x92, 0x89, from.length + 2, 0x80)
        .text(from)
        .raw(0x8A, 0x80, 0x8E, 0x02, 0x10, 0x00, 0x88, 0x05, 0x81, 0x03, 0x03, 0xF4, 0x80, 0x83)
        .text(location)
        .done()
}
