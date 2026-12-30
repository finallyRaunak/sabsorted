// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import android.Manifest
import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Telephony
import android.telephony.PhoneNumberUtils
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException

/** The role, contacts, number forms, SIMs and clock of this phone. */
@Suppress("TooManyFunctions") // One for each thing asked of the phone.
class AndroidPhoneFacts(
    context: Context,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : SmsAccess,
    ContactBook,
    NumberFormatter,
    SimCards,
    PhoneClock {
    private val context = context.applicationContext

    override fun isReady(): Boolean = orNull { granted(Manifest.permission.READ_SMS) && holdsRole() } == true

    private fun holdsRole(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
        } else {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        }

    override suspend fun all(): List<Contact>? =
        withContext(dispatcher) {
            orNull {
                if (!granted(Manifest.permission.READ_CONTACTS)) return@orNull null
                val columns = arrayOf(Phone.NUMBER, Phone.DISPLAY_NAME)
                context.contentResolver
                    .rows(Phone.CONTENT_URI, columns, null, null) { row ->
                        // A number with no name is still a contact's.
                        row.text(Phone.NUMBER)?.let { Contact(it, row.text(Phone.DISPLAY_NAME) ?: it) }
                    }.filterNotNull()
                    .takeIf { granted(Manifest.permission.READ_CONTACTS) }
            }
        }

    // When even that cannot be asked, nothing is taken as withdrawn.
    override fun isAllowed(): Boolean = orNull { granted(Manifest.permission.READ_CONTACTS) } != false

    override fun toE164(
        number: String,
        countryIso: String,
    ): String? = orNull { PhoneNumberUtils.formatNumberToE164(number, countryIso) }

    override suspend fun countryOf(subId: Int?): String? =
        withContext(dispatcher) {
            val sim = subId?.let { id -> activeSims()?.firstOrNull { it.subscriptionId == id } }
            orNull { countryCodeOf(sim?.countryIso) }
        }

    override suspend fun anyAbroad(): Boolean? =
        withContext(dispatcher) { orNull { anyAbroadOf(activeSims()?.map { it.countryIso }) } }

    /**
     * This phone's numbers by SIM; a SIM that does not tell its number is left out. Null when the SIMs cannot
     * be asked about. An app that may read SMS may read them too, without a permission of its own.
     */
    suspend fun ownNumbers(): Map<Int, String>? =
        withContext(dispatcher) {
            activeSims()
                ?.mapNotNull { sim -> numberOf(sim.subscriptionId)?.let { sim.subscriptionId to it } }
                ?.toMap()
        }

    // What replaced it since Android 13 asks for a further permission. The number identifies nobody here: it only
    // tells which address of a group message is this phone.
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission", "HardwareIds")
    private fun numberOf(subId: Int): String? =
        orNull {
            context
                .getSystemService(TelephonyManager::class.java)
                ?.createForSubscriptionId(subId)
                ?.line1Number
                ?.takeIf { it.isNotBlank() }
        }

    override fun nowMs(): Long = System.currentTimeMillis()

    override fun zone(): ZoneId = ZoneId.systemDefault()

    // Null when they cannot be asked about, also on a device without telephony, where Android 15 and later throw.
    // Lint does not see the check inside, or that a SecurityException is caught.
    @SuppressLint("MissingPermission")
    private fun activeSims(): List<SubscriptionInfo>? =
        orNull {
            if (granted(Manifest.permission.READ_PHONE_STATE)) {
                context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList
            } else {
                null
            }
        }

    private fun granted(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Null when Android refuses or fails; the error is dropped, since it could quote a number. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun <T> orNull(ask: () -> T): T? =
        try {
            ask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
}
