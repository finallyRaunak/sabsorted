// What the person does: writing and sending, the buttons of an alert, rules about senders, the app itself.

package com.itoolverse.sabsorted.messaging.sequence

import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.settings.UndoTime
import com.itoolverse.sabsorted.data.user.SendRow
import com.itoolverse.sabsorted.data.user.SendState
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.EXTRA_CHAT
import com.itoolverse.sabsorted.messaging.alert.EXTRA_HEARD
import com.itoolverse.sabsorted.messaging.alert.EXTRA_SUB
import com.itoolverse.sabsorted.messaging.alert.EXTRA_TAG
import com.itoolverse.sabsorted.messaging.alert.Posting
import com.itoolverse.sabsorted.messaging.alert.TapKind
import com.itoolverse.sabsorted.messaging.alert.alertWant
import com.itoolverse.sabsorted.messaging.mms.PictureStart
import com.itoolverse.sabsorted.messaging.mms.TextPick
import com.itoolverse.sabsorted.messaging.mms.photo
import com.itoolverse.sabsorted.messaging.receive.HeldMessage
import com.itoolverse.sabsorted.messaging.send.BoxText
import com.itoolverse.sabsorted.messaging.send.OutsideIntent
import com.itoolverse.sabsorted.messaging.send.replyCall
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

private fun World.tapped(
    way: Way,
    chat: String,
): Tapped {
    val n = ++model.made
    return Tapped("made-up ${way.name.lowercase()} m$n.", way, chat).also {
        it.tappedIn = process
        it.isUndo =
            way in listOf(Way.BOX, Way.PICTURE) &&
            runBlocking { phone.settings.settings.first() }.undoTime != UndoTime.OFF
        model.taps += it
        note("  taps $way m$n to ${chat.takeLast(1)}")
    }
}

private fun World.ran(
    tap: Tapped,
    work: suspend Process.() -> Unit,
) {
    if (background(work)) {
        tap.isDone = true
    } else if (phone.isDead) {
        tap.deaths++
    }
}

// What has come back to the box goes when the person writes something else there.
private fun World.overwrite(chat: String) {
    val draft = process.databases.userNow { it.sends().draft(keyOf(chat)) } ?: return
    model.taps.filter { it.text in draft.body }.forEach { it.isOverwritten = true }
}

internal fun World.sendFromBox(step: Step) {
    val chat = SENDERS[step.a % SENDERS.size]
    background {
        phone.settings.update {
            it.copy(undoTime = if (step.b % 3 == 0) UndoTime.OFF else UndoTime.entries.last())
        }
    }
    if (phone.user.isUnreadable || phone.user.held != null) return
    overwrite(chat)
    val tap = tapped(Way.BOX, chat)
    ran(tap) {
        val drafts = send.sender.drafts
        val mark = drafts.boxRead()
        drafts.save(BoxText(keyOf(chat), listOf(chat), tap.text, seen = mark), mark)
        send.sender.fromBox(keyOf(chat), listOf(chat), 1, drafts.boxRead(), drafts.boxRead(), send.sender.leaves())
    }
}

internal fun World.sendPicture(step: Step) {
    val chat = SENDERS[step.a % SENDERS.size]
    if (phone.user.isUnreadable || phone.user.held != null) return
    overwrite(chat)
    val tap = tapped(Way.PICTURE, chat)
    ran(tap) {
        val drafts = send.sender.drafts
        val mark = drafts.boxRead()
        drafts.save(BoxText(keyOf(chat), listOf(chat), tap.text, seen = mark), mark)
        send.attachments.attach(keyOf(chat), listOf(chat), TextPick(photo(4_000), "image/jpeg", "a.jpg"), 1, emptySet())
        send.pictureSender.fromBox(
            keyOf(chat),
            listOf(chat),
            1,
            drafts.boxRead(),
            drafts.boxRead(),
            send.sender.leaves(),
        )
    }
}

private fun World.sends() = process.databases.userNow { it.sends().unsettled(SendState.entries, emptyList()) }

internal fun World.undo(step: Step) {
    val waiting = sends().filter { it.state == SendState.UNDO_WAIT }
    if (waiting.isEmpty()) return
    val send = waiting[step.a % waiting.size]
    note("  undo")
    background { this.send.sender.undo(send.id) }
}

internal fun World.retry(step: Step) {
    val failed = sends().filter { it.state == SendState.FAILED || it.state == SendState.UNKNOWN }
    if (failed.isEmpty()) return
    val row = failed[step.a % failed.size]
    val taps = model.taps.filter { it.text == row.body }
    // Counted up front, as the process may end inside; taken back where the app refuses.
    taps.forEach { it.retries++ }
    note("  retry ${row.body}")
    if (step.b % 2 == 0) successOnTheWay(row)
    background {
        val isHanded =
            if (row.kind == MessageKind.MMS) {
                send.pictureSender.retry(row.id, 1, row.attempt) is PictureStart.HandedOver
            } else {
                send.sender.retry(row.id, 1, row.attempt)
            }
        if (!isHanded) taps.forEach { it.retries-- }
    }
    phone.atSims = null
}

internal fun World.alertTap(step: Step) {
    val alerts = listed().mapNotNull { (tag, posting) -> (posting as? Posting.Message)?.let { tag to it } }
    if (alerts.isEmpty()) return
    val (tag, posting) = alerts[step.a % alerts.size]
    val alert = posting.alert
    val extras =
        mapOf(EXTRA_TAG to tag, EXTRA_HEARD to posting.heard, EXTRA_SUB to 1, EXTRA_CHAT to alert.chatKey)
    // Only a message that has its row can be answered or marked read: the others have no such button.
    val kind =
        when (if (alert.key is AlertKey.Row) step.b % 5 else 3 + step.b % 2) {
            0, 1 -> TapKind.REPLY
            2 -> TapKind.MARK_READ
            3 -> TapKind.COPY
            else -> TapKind.SWIPED
        }
    val chat = alert.chatKey?.removePrefix("PHONE_NUMBER:")
    val tap = chat?.takeIf { kind == TapKind.REPLY && alert.sender != null }?.let { tapped(Way.REPLY, it) }
    if (tap == null) {
        note("  $kind on ${tag.substringBefore(':')}")
        // The person has seen what they act on.
        if (kind == TapKind.SWIPED) phone.android.dismiss(tag)
    }
    val want = alertWant(kind.name, extras::get) { tap?.text } ?: return
    if (tap == null) background { send.actions.on(want) } else ran(tap) { send.actions.on(want) }
}

internal fun World.callReply(step: Step) {
    val chat = SENDERS[step.a % SENDERS.size]
    val tap = tapped(Way.CALL, chat)
    val intent =
        OutsideIntent(
            "android.intent.action.RESPOND_VIA_MESSAGE",
            "smsto:$chat",
            { name -> tap.text.takeIf { name == Intent.EXTRA_TEXT } },
            { null },
        )
    val call = replyCall(intent, false, phone.clock.now())
    var isLetGo = false
    ran(tap) { send.quickReply.handle(call) { isLetGo = true } }
    // Android gives the intent again to the process that comes after one which ended before it let the call go.
    if (phone.isDead && !isLetGo) {
        model.redeliver = { ran(tap) { send.quickReply.handle(replyCall(intent, true, phone.clock.now())) {} } }
    }
}

private val OPPOSITE = mapOf(Mark.BLOCKED to Mark.TRUSTED, Mark.TRUSTED to Mark.BLOCKED)

internal fun World.rule(step: Step) {
    val sender = SENDERS[step.a % SENDERS.size]
    val mark = Mark.entries[step.b / 8 % Mark.entries.size]
    val on = step.b % 6 < 4
    note("  $mark ${sender.takeLast(1)} = $on")
    // A block and trust take each other's place.
    val opposite = if (on) OPPOSITE[mark] else null
    // Unknown while it is being made: what is lifted may already count as lifted.
    listOfNotNull(mark.takeIf { !on }, opposite).forEach {
        model.saved.getValue(it) -= sender
        model.sure -= "$it $sender"
    }
    val wasMaybe = sender in model.maybe.getValue(mark)
    if (on) {
        model.maybe.getValue(mark) += sender
        excuseNotYetAlerted(sender)
    }
    // Lifting a rule, or trusting, lets it be heard again: from now on it is not held to silence.
    louder(sender)
    background {
        val outcome = decide(mark, sender, on)
        if (outcome != DecisionOutcome.DONE) {
            if (on && !wasMaybe && sender !in model.saved.getValue(mark)) model.maybe.getValue(mark) -= sender
            return@background
        }
        if (on) {
            model.saved.getValue(mark) += sender
            // Also where one asked for earlier, and saved just now, had taken its place.
            model.maybe.getValue(mark) += sender
            model.savedAtDeath["$mark $sender"] = model.deaths
            opposite?.let {
                model.saved.getValue(it) -= sender
                model.maybe.getValue(it) -= sender
            }
        } else {
            // One asked for earlier, which waited for the database, has been saved before this one.
            model.saved.getValue(mark) -= sender
            model.maybe.getValue(mark) -= sender
            louder(sender)
        }
    }
}

private suspend fun Process.decide(
    mark: Mark,
    sender: String,
    on: Boolean,
): DecisionOutcome {
    val key = keyOf(sender)
    return when {
        mark != Mark.SPAM -> {
            data.decisions.setOnList(key, SenderList.valueOf(mark.name), on).outcome
        }

        on -> {
            data.decisions.markSpam(key).outcome
        }

        else -> {
            val rules = data.decisions.spamRules().first() ?: return DecisionOutcome.MESSAGE_CHANGED
            val mine = rules.filter { it.senderKey == key }
            mine.map { data.decisions.removeSpamRule(it).outcome }.firstOrNull { it != DecisionOutcome.DONE }
                ?: DecisionOutcome.DONE
        }
    }
}

private fun World.louder(sender: String) {
    model.sms.filter { it.sender == sender }.forEach {
        it.mustBeSilent =
            it.mustBeSilent && isSilenced(sender, it.isCode)
    }
    model.notices.filter { it.sender == sender }.forEach {
        it.mustBeSilent = it.mustBeSilent && isSilenced(sender, false)
    }
}

// A message whose alert is still to come, held or with no announcement that ran to its end, is alerted by the
// rules of that moment (DATA-18).
private fun World.excuseNotYetAlerted(sender: String) {
    look()
    val held = Seen(this).held
    model.sms
        .filter { sms -> sms.sender == sender && tagsNow(sms).none { tag -> isHeardOf(tag, sms.isCode) } }
        .filter { sms -> !sms.isTaken || held.any { it is HeldMessage.Sms && it.sms.body == sms.body } }
        .forEach {
            noteRules(it, sender)
        }
    model.notices
        .filter { it.sender == sender && !it.isTaken && it.tags.none { tag -> isHeardOf(tag) } }
        .forEach {
            noteRules(it, sender)
        }
}

internal fun World.roleToggle() {
    phone.role = !phone.role
    note("  role ${phone.role}")
    val isSmsApp = phone.role
    background { events.on(Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED, isSmsApp) }
}
