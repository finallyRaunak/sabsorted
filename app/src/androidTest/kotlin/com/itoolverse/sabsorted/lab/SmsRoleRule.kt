package com.itoolverse.sabsorted.lab

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Telephony
import androidx.test.platform.app.InstrumentationRegistry
import com.itoolverse.sabsorted.messaging.receive.SystemReceiver
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

private const val SMS_ROLE = "android.app.role.SMS"

// So that moving the role does not end the process the test runs in.
private const val DONT_KILL_APP = 1
private const val ROLE_WAIT_MILLIS = 10_000L
private const val TICK_MILLIS = 250L

/** A test that runs as an app that is not the SMS app. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION)
annotation class WithoutSmsRole

/**
 * Makes the app the SMS app for one test, on an emulator only, and gives the role back.
 *
 * Every permission the app asks for is granted first: one that only came with the role would be
 * taken away with it, and Android ends the process of an app that loses a permission.
 */
class SmsRoleRule : TestRule {
    override fun apply(
        base: Statement,
        description: Description,
    ): Statement =
        object : Statement() {
            override fun evaluate() {
                assumeTrue("Only on an emulator", isLabEmulator())
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                setSystemEvents(context, PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                try {
                    asTheSmsApp(context)
                } finally {
                    setSystemEvents(context, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
                }
            }

            private fun asTheSmsApp(context: Context) {
                grantPermissions(context)
                if (description.getAnnotation(WithoutSmsRole::class.java) != null) {
                    base.evaluate()
                    return
                }
                val previous = Telephony.Sms.getDefaultSmsPackage(context)
                try {
                    takeSmsRole(context)
                    base.evaluate()
                } finally {
                    giveSmsRoleBack(context, previous)
                }
            }
        }
}

// It wakes when the role moves, and looks for missed alerts: the rows of the test would be marked seen.
private fun setSystemEvents(
    context: Context,
    state: Int,
) {
    context.packageManager.setComponentEnabledSetting(
        ComponentName(context, SystemReceiver::class.java),
        state,
        PackageManager.DONT_KILL_APP,
    )
}

private fun grantPermissions(context: Context) {
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    // Android says no to those that are not granted this way, and nothing happens.
    info.requestedPermissions?.forEach { shell("pm grant ${context.packageName} $it") }
}

internal fun takeSmsRole(context: Context) {
    val app = context.packageName
    val taken =
        waitFor {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                shell("cmd role add-role-holder $SMS_ROLE $app $DONT_KILL_APP")
            } else {
                shell("settings put secure sms_default_application $app")
                shell("appops set $app WRITE_SMS allow")
            }
            LabRole(context).isHeld()
        }
    assertTrue("The SMS role could not be taken", taken)
}

internal fun giveSmsRoleBack(
    context: Context,
    previous: String?,
) {
    val app = context.packageName
    if (previous == app) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val move = if (previous.isNullOrEmpty()) "remove-role-holder" else "add-role-holder"
        shell("cmd role $move $SMS_ROLE ${previous.takeUnless { it.isNullOrEmpty() } ?: app} $DONT_KILL_APP")
    } else {
        shell("settings put secure sms_default_application ${previous.takeUnless { it.isNullOrEmpty() } ?: "null"}")
        shell("appops set $app WRITE_SMS ignore")
    }
    assertTrue("The SMS role could not be given back", waitFor { !LabRole(context).isHeld() })
}

private fun waitFor(check: () -> Boolean): Boolean {
    val end = SystemClock.elapsedRealtime() + ROLE_WAIT_MILLIS
    while (!check()) {
        if (SystemClock.elapsedRealtime() > end) return false
        SystemClock.sleep(TICK_MILLIS)
    }
    return true
}

private fun shell(command: String): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    // Reading to the end is also what waits for the command to finish.
    return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
}
