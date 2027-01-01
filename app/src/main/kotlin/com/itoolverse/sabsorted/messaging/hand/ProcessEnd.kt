// What an end by an error needs, made before anything else in the process.

package com.itoolverse.sabsorted.messaging.hand

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat

private const val KILLED = 10

/** The application has one, made in `attachBaseContext`, and gives it to all that shares it. */
interface EndSource {
    val processEnd: ProcessEnd
}

/** Opens nothing when made. */
class ProcessEnd(
    private val context: Context,
) {
    val inHand = InHand()
    val record = EndRecordFile(context.filesDir)
    val appVersion: Long =
        runCatching {
            PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))
        }.getOrDefault(0)

    /** -1 when it cannot be read. */
    fun bootCount(): Int =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)

    fun handler(): Thread.UncaughtExceptionHandler =
        OwnEnd(
            inHand = inHand,
            record = record,
            clock = System::currentTimeMillis,
            end = {
                Process.killProcess(Process.myPid())
                Runtime.getRuntime().exit(KILLED)
            },
            appVersion = appVersion,
            elapsed = SystemClock::elapsedRealtime,
            bootCount = ::bootCount,
        )
}
