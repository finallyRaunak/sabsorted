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
        return (copies(posting, facts.privacy) + answers).take(MOST_BUTTONS)
    }

    private fun copies(
        posting: Posting.Message,
        privacy: AlertPrivacy,
    ): List<AlertTap> {
        val alert = posting.alert
        val isLastCopy = alert.content == AlertContent.LAST_COPY
        if (!privacy.copyButtonInAlerts || !(isLastCopy || alert.content == AlertContent.TEXT)) return emptyList()
        val codes =
            alert.codes
                ?.codes
                .orEmpty()
                .mapNotNull { shown(it.value, CODE_CHARS) }
        val unlockFirst = privacy.appLock || !privacy.copyCodesWhileLocked
        val copy = tap(posting, TapKind.COPY).copy(unlockFirst = unlockFirst, asksApp = privacy.appLock)
        // Under app lock neither the codes nor how many there are is told. A last copy shows its text all the same.
        return if (privacy.appLock && !isLastCopy) {
            if (codes.isEmpty()) emptyList() else listOf(copy)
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
        val sim = facts.sim
        return when {
            // The app asks to unlock before anything is written.
            facts.privacy.appLock || sim == ReplySim.OpenChat -> openChat

            sim is ReplySim.Direct -> tap(posting, TapKind.REPLY).copy(subId = sim.subId, slot = sim.slot)

            else -> null
        }
    }

    private fun tap(
        posting: Posting,
        kind: TapKind,
    ) = AlertTap(kind, posting.tag, posting.heard)
}
