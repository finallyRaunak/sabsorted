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
    /**
     * [isSmsApp] is what a change of the SMS app says of this one. [onAlerted] is called once the missed alerts
     * are out, where there are any to look for.
     */
    suspend fun on(
        action: String?,
        isSmsApp: Boolean?,
        onAlerted: () -> Unit = {},
    ) {
        when (action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                start().run(
                    StartReason.PROCESS,
                    onAlerted,
                )
            }

            Intent.ACTION_TIME_CHANGED -> {
                start().run(StartReason.TIME_SET, onAlerted)
            }

            Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED -> {
                isSmsApp?.let { roleChanged(it, onAlerted) }
            }
        }
    }

    // Without the role nothing is written and no message alerted. The one thing said is that it is gone (ROLE-3).
    private suspend fun roleChanged(
        isSmsApp: Boolean,
        onAlerted: () -> Unit,
    ) {
        val warning = AlertKey.Problem(ProblemKind.ROLE_LOST)
        if (isSmsApp) {
            alerts().remove(warning)
            start().run(StartReason.ROLE_REGAINED, onAlerted)
        } else if (phoneState.readOrNull()?.hadRole == true) {
            alerts().problem(warning, null)
        }
    }
}
