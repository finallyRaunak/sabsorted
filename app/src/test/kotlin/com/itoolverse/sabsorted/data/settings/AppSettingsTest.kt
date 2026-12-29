// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

import com.itoolverse.sabsorted.parser.Category
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val settings = AppSettings()

    @Test
    fun `looks and the inbox start as documented`() {
        assertEquals(Theme.SYSTEM, settings.theme)
        assertEquals(Colour.BLUE, settings.colour)
        assertEquals(Language.SYSTEM, settings.language)
        assertEquals(SwipeAction.MARK_READ, settings.swipeRight)
        assertEquals(SwipeAction.ARCHIVE, settings.swipeLeft)
        assertEquals(
            listOf(Category.PEOPLE, Category.MONEY, Category.ORDERS, Category.OFFERS, Category.OTP),
            settings.categoryOrder,
        )
        assertEquals(emptySet<Category>(), settings.hiddenCategories)
        assertTrue(settings.showTags)
    }

    @Test
    fun `codes are only copied or deleted when the person asks`() {
        assertFalse(settings.copyCodesAutomatically)
        assertFalse(settings.copyCodesWhileLocked)
        assertTrue(settings.copyButtonInAlerts)
        assertFalse(settings.deleteOldCodes)
        assertFalse(settings.lockCodeList)
    }

    @Test
    fun `sending and picture messages start as documented`() {
        assertEquals(UndoTime.OFF, settings.undoTime)
        assertFalse(settings.deliveryReports)
        assertFalse(settings.signatureOn)
        assertEquals("", settings.signature.text)
        assertEquals(NewChatSim.PHONE_DEFAULT, settings.newChatSim)
        assertFalse(settings.soundWhenSent)
        assertTrue(settings.downloadPictures)
        assertFalse(settings.downloadWhileRoaming)
        assertEquals(GroupSending.GROUP_MESSAGE, settings.groupSending)
        assertNull(settings.pictureSizeLimitKb)
    }

    @Test
    fun `the bin, the lock and backup start as documented`() {
        assertEquals(BinLimit.DAYS_30, settings.binLimit)
        assertEquals(listOf(7, 30, 90, null), BinLimit.entries.map { it.days })
        assertEquals(LockAfter.ONE_MINUTE, settings.lockAfter)
        assertTrue(settings.hideOnLockScreen)
        assertFalse(settings.blockScreenshots)
        assertFalse(settings.hideAmounts)
        assertTrue(settings.weeklyBackup)
        assertTrue(settings.backupCopyReminder)
    }

    @Test
    fun `the signature is not printed`() {
        val signed = settings.copy(signature = Signature("made-up words"))

        assertFalse("made-up" in signed.toString())
        assertFalse("made-up" in signed.signature.toString())
    }
}
