// Which buttons a message's alert has (ALERT-8, OTP-3, LOCK-4).

package com.itoolverse.sabsorted.messaging.alert

private const val MOST_BUTTONS = 3
private const val MOST_CODES = 2

object AlertButtons {
    /** In the order shown: Copy, Copy, Reply, Mark read; what does not fit is left out. */
    fun of(
        posting: Posting.Message,
        facts: AlertFacts,
    ): List<AlertTap> {
        val alert = posting.alert
        // Anything that answers or marks takes a row. Without one, the alert may be all there is.
        val answers =
            if (alert.key is AlertKey.Row) {
                listOfNotNull(reply(posting, facts), tap(posting, TapKind.MARK_READ))
            } else {
                emptyList()
            }
        return (copies(posting, facts) + answers).take(MOST_BUTTONS)
    }

    private fun copies(
        posting: Posting.Message,
        facts: AlertFacts,
    ): List<AlertTap> {
        val alert = posting.alert
        val privacy = facts.privacy
        val isLastCopy = alert.content == AlertContent.LAST_COPY
        if (!privacy.copyButtonInAlerts || !(isLastCopy || alert.content == AlertContent.TEXT)) return emptyList()
        val codes =
            alert.codes
                ?.codes
                .orEmpty()
                .mapNotNull { shown(it.value, CODE_CHARS) }
        val isHidden = facts.isContentHidden(alert)
        val unlockFirst = privacy.appLock || !privacy.copyCodesWhileLocked
        val copy = tap(posting, TapKind.COPY).copy(unlockFirst = unlockFirst, asksApp = privacy.appLock)
        // Where content is hidden, neither the codes nor how many there are is told: one button, which under app
        // lock has the app find the code, and on a locked phone carries the first one where no one can read it.
        return if (isHidden) {
            listOfNotNull(codes.firstOrNull()?.let { if (privacy.appLock) copy else copy.copy(code = it) })
        } else {
            codes.take(MOST_CODES).mapIndexed { index, code -> copy.copy(index = index, code = code) }
        }
    }

    private fun reply(
        posting: Posting.Message,
        facts: AlertFacts,
    ): AlertTap? {
        val alert = posting.alert
        val isMarked = alert.mark != AlertMark.NONE && !alert.isOfCode
        val canReply = alert.chatKey != null && canBeAnswered(alert.sender)
        if (facts.isReduced || isMarked || !canReply) return null
        val openChat = tap(posting, TapKind.CHAT)
        // Without an answer yet it opens the chat, in the place it keeps, so that no late answer moves a button.
        // Under app lock the app asks to unlock before anything is written.
        val sim = facts.sim.takeUnless { facts.privacy.appLock }
        // A group's answer is not taken in the alert. Its chat key has one person to a line.
        val isGroup = '\n' in alert.chatKey.orEmpty()
        return if (sim is ReplySim.Direct && !isGroup) {
            tap(posting, TapKind.REPLY).copy(subId = sim.subId, slot = sim.slot, chatKey = alert.chatKey)
        } else {
            openChat
        }
    }

    private fun tap(
        posting: Posting,
        kind: TapKind,
    ) = AlertTap(kind, posting.tag, posting.heard)
}
