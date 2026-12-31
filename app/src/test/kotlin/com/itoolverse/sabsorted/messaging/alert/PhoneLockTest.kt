package com.itoolverse.sabsorted.messaging.alert

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhoneLockTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val lock = AndroidPhoneLock(context)

    private fun phone(
        keyguard: Boolean,
        screenOn: Boolean,
    ) {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(keyguard)
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(screenOn)
    }

    @Test
    fun `locked is a keyguard up or a screen off`() {
        phone(keyguard = false, screenOn = true)
        assertEquals(false, lock.isLocked())

        phone(keyguard = true, screenOn = true)
        assertEquals(true, lock.isLocked())

        phone(keyguard = false, screenOn = false)
        assertEquals(true, lock.isLocked())
    }
}
