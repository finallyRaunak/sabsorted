// The alerts that full sorting has something more to say of (DATA-16, RULE-43, RULE-60).

package com.itoolverse.sabsorted.messaging.receive

import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.textOf
import com.itoolverse.sabsorted.messaging.alert.AlertContent
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.AlertMark
import com.itoolverse.sabsorted.messaging.alert.AlertWay
import com.itoolverse.sabsorted.messaging.hand.InHand

/** Each changes without a sound, and only one that is showing. */
@Suppress("LongParameterList") // What it reads, asks and alerts with.
class AlertUpdates(
    private val parts: ReceiveParts,
    private val inHand: InHand,
    private val phone: CheckedPhone,
    private val sorted: suspend (Map<MessageRef, Long>) -> Map<MessageRef, SortedAs>,
    private val read: suspend (List<MessageRef>) -> List<StoredMessage>,
    private val again: (List<MessageRef>) -> Unit = {},
    private val checks: BoundedCheck = BoundedCheck(),
    private val unsavedWaitMs: Long = 2_000,
    private val ownNumbers: suspend () -> OwnNumbers = { OwnNumbers() },
) : AfterSorting {
    override suspend fun run(refs: Collection<MessageRef>?) {
        // A look at everything is after no sorting: only what was just sorted changes an alert.
        if (refs == null || !phone.access.isReady()) return
        if (inHand.hasUnsaved) inHand.awaitEmpty(unsavedWaitMs)
        val free = refs.filterNot { ref -> inHand.afterRelease(ref) { again(listOf(ref)) } }
        val messages = if (free.isEmpty()) emptyList() else read(free).filter { it.box == MessageBox.INBOX }
        val says = if (messages.isEmpty()) emptyMap() else sorted(messages.associate { it.ref to it.dateMs })
        messages.forEach { message -> says[message.ref]?.let { update(message, it) } }
    }

    private suspend fun update(
        message: StoredMessage,
        says: SortedAs,
    ) {
        val alerts = parts.messageAlerts()
        val isDue = says.mark != AlertMark.NONE && alerts.isShowing(AlertKey.Row(message.ref, message.dateMs))
        if (!isDue) return
        val isSms = message.ref.kind == MessageKind.SMS
        val saved =
            SavedMessage(
                Kept.Row(message.ref),
                message.sender,
                textOf(message),
                message.subId,
                message.dateMs,
                message.dateSentMs.takeIf { isSms },
                AlertContent.TEXT,
                if (isSms) null else wholeChat(message, parts, ownNumbers),
            )
        val judged = judge(saved, parts, checks)
        // A clear code word without a number is a code too.
        if (judged.codes?.isProtected != true) {
            val changed = judged.with(way = AlertWay.SILENT, mark = says.mark)
            alerts.update(alertsOf(saved, changed, null, "").single())
        }
    }
}
