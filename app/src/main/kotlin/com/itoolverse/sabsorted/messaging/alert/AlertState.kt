// What an alert is decided and built by, without a database (DATA-17).

package com.itoolverse.sabsorted.messaging.alert

import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.keyThatActs
import com.itoolverse.sabsorted.data.store.NumberFormatter
import com.itoolverse.sabsorted.data.store.anyAbroadOf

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
    /** Whether a SIM of another country than India is in the phone. */
    val anyAbroad: Boolean = anyAbroadOf(simCountries.values.toList()) == true,
) {
    override fun toString() = "AlertState(content hidden)"
}

/** Without a state it may be that app lock is on, so it counts as on. */
fun AlertState?.privacy(): AlertPrivacy = this?.privacy ?: AlertPrivacy(appLock = true)

/** The key of [sender] that the person's lists act on, with the country of the SIM it came to. */
fun AlertState.senderKeyOf(
    sender: String?,
    subId: Int?,
    formatter: NumberFormatter,
): String? {
    val country = subId?.let { simCountries[it] }
    val key = KeyMaker(formatter, OwnNumbers()).senderKey(sender, country) ?: return null
    return keyThatActs(key.value, key.assumed, anyAbroad)
}
