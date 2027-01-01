// A change of a decision or setting, as far as the alert snapshot has to know it before the database does.

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.settings.AppSettings
import com.itoolverse.sabsorted.data.user.SenderList

/**
 * A change that makes alerts quieter or shows more is written to the database first, and the file follows. One
 * that makes them louder or hides more is put in the file first, by [early], which only ever does that. So a
 * process that dies in between errs towards alerting and towards hiding.
 */
class AlertChange private constructor(
    internal val early: ((AlertState) -> AlertState)?,
) {
    @Suppress("TooManyFunctions") // One for each kind of change.
    companion object {
        /** A spam rule added, a chat marked as spam, or anything else that only silences. */
        fun quieter() = AlertChange(null)

        fun onList(
            senderKey: String,
            list: SenderList,
            listed: Boolean,
        ): AlertChange =
            when (list) {
                SenderList.BLOCKED -> {
                    if (listed) quieter() else louder { copy(blocked = blocked - senderKey) }
                }

                SenderList.MUTED -> {
                    if (listed) quieter() else louder { copy(muted = muted - senderKey) }
                }

                // Trust also ends a block.
                SenderList.TRUSTED -> {
                    if (listed) {
                        louder { copy(trusted = trusted + senderKey, blocked = blocked - senderKey) }
                    } else {
                        quieter()
                    }
                }

                // Not part of the snapshot.
                SenderList.NOT_SPAM -> {
                    quieter()
                }
            }

        fun groupMuted(
            chatKey: String,
            muted: Boolean,
        ) = if (muted) quieter() else louder { copy(mutedGroups = mutedGroups - chatKey) }

        /** [senderKey] is null for a word rule, which the snapshot does not hold. */
        fun spamRuleRemoved(senderKey: String?) =
            if (senderKey == null) quieter() else louder { copy(spam = spam - senderKey) }

        /** Which senders' rules end is only known inside the write, so all count as ended until it is done. */
        fun notSpam() = louder { copy(spam = emptySet()) }

        /** An undo may take back any silencing, so none counts until it is done. */
        fun undo() =
            louder { copy(blocked = emptySet(), muted = emptySet(), spam = emptySet(), mutedGroups = emptySet()) }

        fun appLock(on: Boolean) = louder { copy(privacy = privacy.copy(appLock = privacy.appLock || on)) }

        /** For any change of the settings: of each, what hides more counts until it is saved. */
        fun settings(after: AppSettings) =
            louder {
                copy(
                    privacy =
                        privacy.copy(
                            hideOnLockScreen = privacy.hideOnLockScreen || after.hideOnLockScreen,
                            copyCodesAutomatically =
                                privacy.copyCodesAutomatically && after.copyCodesAutomatically,
                            copyCodesWhileLocked = privacy.copyCodesWhileLocked && after.copyCodesWhileLocked,
                            copyButtonInAlerts = privacy.copyButtonInAlerts && after.copyButtonInAlerts,
                        ),
                )
            }

        private fun louder(early: AlertState.() -> AlertState) = AlertChange(early)
    }
}
