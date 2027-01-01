package com.itoolverse.sabsorted.messaging.mms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File

private const val FOLDER = "mms"

/** The process Android's MMS service runs in. */
private const val PHONE_PACKAGE = "com.android.phone"

/** Where the fetched files and the answers are, and no other file. */
fun mmsFolder(context: Context): File = File(context.filesDir, FOLDER).apply { mkdirs() }

/** Gives [mmsFolder] out, one file at a time, to whoever is granted it. Declared in the manifest, not exported. */
class MmsFileProvider : FileProvider(com.itoolverse.sabsorted.R.xml.mms_files)

/**
 * [MmsPort] over Android's SmsManager. Each call grants the MMS service one file, to write a fetch or to read an
 * answer, and [release] takes the grant back.
 */
@Suppress("TooManyFunctions") // One for each thing asked of Android.
class AndroidMmsPort(
    context: Context,
) : MmsPort {
    private val context = context.applicationContext

    // The receive permission is held with the role; without it the call throws.
    @SuppressLint("MissingPermission")
    override fun fetch(
        location: String,
        file: String,
        subId: Int?,
        address: MmsAddress,
    ) {
        val uri = granted(file, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        manager(subId).downloadMultimediaMessage(context, location, uri, null, request(address))
    }

    @SuppressLint("MissingPermission")
    override fun send(
        file: String,
        location: String,
        subId: Int?,
        address: MmsAddress,
    ) {
        val uri = granted(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val manager = manager(subId)
        // Some networks want an answer at the notice's own address; the others at their usual one.
        val toNotice = manager.carrierConfigValues.getBoolean(SmsManager.MMS_CONFIG_NOTIFY_WAP_MMSC_ENABLED)
        manager.sendMultimediaMessage(context, uri, location.takeIf { toNotice }, null, request(address))
    }

    // False where nothing is set, which is Android's own default.
    override fun appendsTransactionId(subId: Int?): Boolean =
        manager(subId).carrierConfigValues.getBoolean(SmsManager.MMS_CONFIG_APPEND_TRANSACTION_ID)

    override fun release(file: String) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.revokeUriPermission(uriOf(file), flags) }
    }

    override fun isRoaming(subId: Int?): Boolean {
        val phone = context.getSystemService(TelephonyManager::class.java) ?: return false
        return (subId?.let(phone::createForSubscriptionId) ?: phone).isNetworkRoaming
    }

    override fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)

    override fun elapsedMs() = SystemClock.elapsedRealtime()

    private fun uriOf(file: String): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.$FOLDER", File(mmsFolder(context), file))

    private fun granted(
        file: String,
        flag: Int,
    ): Uri = uriOf(file).also { context.grantUriPermission(PHONE_PACKAGE, it, flag) }

    /** Explicit, with nothing but the address. Mutable, so that Android can add the status of the server. */
    private fun request(address: MmsAddress): PendingIntent {
        val intent =
            Intent(context, FetchResultReceiver::class.java).setData(address.toUriString().toUri())
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, flags)
    }

    private fun manager(subId: Int?): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(SmsManager::class.java)
            subId?.let(manager::createForSubscriptionId) ?: manager
        } else {
            @Suppress("DEPRECATION") // Their replacements came with API 31.
            subId?.let(SmsManager::getSmsManagerForSubscriptionId) ?: SmsManager.getDefault()
        }
}
