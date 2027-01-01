package com.itoolverse.sabsorted.messaging.mms

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.FileProvider
import com.itoolverse.sabsorted.messaging.send.ResultAddress
import com.itoolverse.sabsorted.messaging.send.toUri
import java.io.File

/** The process Android's MMS service runs in. */
private const val PHONE_PACKAGE = "com.android.phone"

// The values of Settings.Global.WIFI_ON in which Wi-Fi is on, as Android's Wi-Fi service writes them.
private const val WIFI_ON = 1
private const val WIFI_ON_IN_FLIGHT_MODE = 2

/** Android's side of handing a picture message over. */
fun interface PictureSendPort {
    /**
     * Asks Android to send the encoded message in [file] for the SIM [subId]. Returns at once; the result comes
     * back under [address]. Only Android's MMS service is let read the file. After any throw it is not known
     * whether the message goes.
     */
    fun send(
        file: String,
        subId: Int,
        address: ResultAddress,
    )

    /** Flight mode is on and Wi-Fi off: nothing can carry a picture message. */
    fun isCutOff(): Boolean = false
}

/** [airplane] and [wifi] are the values of Settings.Global. */
internal fun isCutOffBy(
    airplane: Int,
    wifi: Int,
): Boolean = airplane != 0 && wifi != WIFI_ON && wifi != WIFI_ON_IN_FLIGHT_MODE

/** [PictureSendPort] over Android's SmsManager. [folder] is where [SendFiles] keeps its files. */
class AndroidPictureSendPort(
    context: Context,
    private val folder: File,
) : PictureSendPort {
    private val context = context.applicationContext

    // A setting that cannot be found is taken as one that lets the message be handed over.
    override fun isCutOff(): Boolean {
        val resolver = context.contentResolver
        return isCutOffBy(
            Settings.Global.getInt(resolver, Settings.Global.AIRPLANE_MODE_ON, 0),
            Settings.Global.getInt(resolver, Settings.Global.WIFI_ON, WIFI_ON),
        )
    }

    // The send permission is held with the role; without it the call throws.
    @SuppressLint("MissingPermission")
    override fun send(
        file: String,
        subId: Int,
        address: ResultAddress,
    ) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.mms", File(folder, file))
        context.grantUriPermission(PHONE_PACKAGE, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Explicit, with nothing but the address. Mutable, so that Android can add the server's answer.
        val intent = Intent(context, PictureResultReceiver::class.java).setData(address.toUri())
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val result = PendingIntent.getBroadcast(context, 0, intent, flags)
        manager(subId).sendMultimediaMessage(context, uri, null, null, result)
    }

    private fun manager(subId: Int): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subId)
        } else {
            @Suppress("DEPRECATION") // Its replacement came with API 31.
            SmsManager.getSmsManagerForSubscriptionId(subId)
        }
}
