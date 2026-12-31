// Which row may be written as alerted with no alert, said from the data model and not from the app's code.

package com.itoolverse.sabsorted.data.sequence

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.isIncoming

/** Another app's: a few messages are, from their arrival on. */
internal val Uid.isOthers get() = number % 11 == 7

/** A code of this message can no longer be owed its sound (DATA-16, DATA-18, a message's time). */
private fun SequenceApp.mayNotRing(one: Live): Boolean {
    val message = one.full
    val date = message.dateMs
    val sent = message.dateSentMs ?: date
    // The sent time is the message's time when it arrived more than a day after it was sent ahead.
    val time = if (sent - date > DAY_MS) sent else date
    // A picture message keeps whole seconds, and the floor is cut down to them.
    val floor = floorMs?.let { if (message.ref.kind == MessageKind.MMS) it / SECOND * SECOND else it }
    val isOld = maxOf(date, sent) < phone.now - DAY_MS
    val isBeforeFloor = floor != null && time < floor
    return message.isRead || !message.box.isIncoming || isOld || isBeforeFloor || one.uid.isOthers
}

/**
 * The same message, or one that nothing tells from it: written with a part unread, and all that was read then
 * is the same now. The second is a documented limit of unread parts.
 */
private fun SeenRow.goesOnWith(one: Live): Boolean {
    val isSame = of != null && (of === one || of.uid.ident == one.uid.ident)
    return isSame || (read != null && readTheSame(read, one.full))
}

private fun readTheSame(
    then: StoredMessage,
    now: StoredMessage,
): Boolean {
    val unread = then.parts.filter { it.text == null && it.sha256 == null }.map { it.index }
    val isAround = then.dateMs == now.dateMs && then.box == now.box && then.parties == now.parties
    val isHead = isAround && then.subject == now.subject && then.parts.map { it.index } == now.parts.map { it.index }
    return unread.isNotEmpty() && isHead &&
        then.parts.zip(now.parts).all { (old, new) ->
            old.index in unread || (old.text == new.text && old.sha256 == new.sha256)
        }
}

/**
 * Looked at after every step, so that a mark is judged by what was true of the message when it was written. A
 * mark that was there goes on with its own message only, not with another one that takes the id or the text.
 */
internal suspend fun SequenceApp.checkAlerted(op: Op) {
    // Every row an import writes is alerted.
    val mayHaveImported =
        op.kind == OpKind.DERIVED_LOST || (isImportOpen && (op.kind == OpKind.START || op.kind == OpKind.DEATH))
    if (op.kind == OpKind.DERIVED_LOST) seenRows.clear()
    val rows = access.derived { it.dao().allRows(0, Int.MAX_VALUE) } ?: return
    isImportOpen = access.derived { it.dao().state(SyncKey.IMPORT_FINISHED) == null } != false
    val at = rows.associateBy { MessageRef(it.kind, it.providerId) }
    seenRows.keys.retainAll(at.keys)
    for ((ref, row) in at) {
        val before = seenRows[ref]
        val isChanged = before?.exactPrint != row.exactPrint || before.isAlerted != row.codeAlerted
        if (isChanged) {
            val one = live[ref]
            seenRows[ref] = SeenRow(row.exactPrint, row.codeAlerted, one, one?.stored())
            val isAlertedNow = op.kind == OpKind.ALERTED && ref == alertedRef
            val isJudged = row.codeAlerted && !mayHaveImported && !isAlertedNow
            if (isJudged && one != null) judgeMark(one, before)
        }
    }
}

private fun SequenceApp.judgeMark(
    one: Live,
    before: SeenRow?,
) {
    val isCarried = before != null && before.isAlerted && before.goesOnWith(one)
    if (!isCarried && !mayNotRing(one)) fail("a code is taken as alerted", say(one))
}
