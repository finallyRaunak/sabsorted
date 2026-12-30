// What an alert is decided and built by, without a database (DATA-17).

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.store.NumberFormatter

/** What the person chose about who sees what of an alert. */
data class AlertPrivacy(
    val appLock: Boolean = false,
    val hideOnLockScreen: Boolean = true,
    val copyCodesAutomatically: Boolean = false,
    val copyCodesWhileLocked: Boolean = false,
    val copyButtonInAlerts: Boolean = true,
)

/** Sender keys and chat keys are those of user.db, and are personal, so nothing here is printed. */
data class AlertState(
    val blocked: Set<String> = emptySet(),
    val muted: Set<String> = emptySet(),
    val trusted: Set<String> = emptySet(),
    /** Senders of the person's spam rules. */
    val spam: Set<String> = emptySet(),
    /** Chat keys of muted group chats. */
    val mutedGroups: Set<String> = emptySet(),
    /** Country code by SIM. */
    val simCountries: Map<Int, String> = emptyMap(),
    val privacy: AlertPrivacy = AlertPrivacy(),
) {
    override fun toString() = "AlertState(content hidden)"
}

/** Without a state it may be that app lock is on, so it counts as on. */
fun AlertState?.privacy(): AlertPrivacy = this?.privacy ?: AlertPrivacy(appLock = true)

/** The key of [sender] as user.db has it, with the country of the SIM it came to. */
fun AlertState.senderKeyOf(
    sender: String?,
    subId: Int?,
    formatter: NumberFormatter,
): String? = KeyMaker(formatter, OwnNumbers()).senderKey(sender, subId?.let { simCountries[it] })?.value
