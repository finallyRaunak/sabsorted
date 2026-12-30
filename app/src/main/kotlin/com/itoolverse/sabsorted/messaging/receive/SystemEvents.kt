// What a start of the phone, an update, a change of the SMS app and a set clock ask for.

package com.itoolverse.sabsorted.messaging.receive

import android.content.Intent
import android.provider.Telephony
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.messaging.alert.AlertKey
import com.itoolverse.sabsorted.messaging.alert.MessageAlerts
import com.itoolverse.sabsorted.messaging.alert.ProblemKind

class SystemEvents(
    private val start: () -> MessagingStart,
    private val phoneState: PhoneStateRepository,
    private val alerts: () -> MessageAlerts,
) {
    /** [isSmsApp] is what a change of the SMS app says of this one. */
    suspend fun on(
        action: String?,
        isSmsApp: Boolean?,
    ) {
        when (action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> start().run(StartReason.PROCESS)
            Intent.ACTION_TIME_CHANGED -> start().run(StartReason.TIME_SET)
            Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED -> isSmsApp?.let { roleChanged(it) }
        }
    }

    // Without the role nothing is written and no message alerted. The one thing said is that it is gone (ROLE-3).
    private suspend fun roleChanged(isSmsApp: Boolean) {
        val warning = AlertKey.Problem(ProblemKind.ROLE_LOST)
        if (isSmsApp) {
            alerts().remove(warning)
            start().run(StartReason.ROLE_REGAINED)
        } else if (phoneState.readOrNull()?.hadRole == true) {
            alerts().problem(warning, null)
        }
    }
}
