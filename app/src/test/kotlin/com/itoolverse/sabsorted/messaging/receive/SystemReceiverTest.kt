package com.itoolverse.sabsorted.messaging.receive

import android.content.Intent
import android.provider.Telephony
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The receiver is open to every app, which can hand it an intent that names it, with whatever inside. */
class SystemReceiverTest {
    private val unreadable: () -> Boolean? = { error("extras of an unknown class") }

    @Test
    fun whatIsNotOneOfTheFourIsLeftUnopened() {
        assertNull(toldBySystem(null, unreadable))
        assertNull(toldBySystem("com.example.OTHER", unreadable))
    }

    @Test
    fun onlyTheChangeOfTheSmsAppIsLookedInto() {
        val others = listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED)

        assertEquals(others, others.mapNotNull { toldBySystem(it, unreadable)?.action })
    }

    @Test
    fun theChangeOfTheSmsAppSaysWhoItIsNow() {
        val change = Telephony.Sms.Intents.ACTION_DEFAULT_SMS_PACKAGE_CHANGED

        assertEquals(listOf(true, false, null), listOf(true, false, null).map { toldBySystem(change) { it }?.isSmsApp })
        assertNull(toldBySystem(change, unreadable)?.isSmsApp)
    }
}
