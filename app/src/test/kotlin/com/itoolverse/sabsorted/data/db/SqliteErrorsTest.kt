// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SqliteErrorsTest {
    @Test
    fun corruptAndNotADatabaseAreDamageAlsoAsExtendedCodes() {
        for (code in listOf(11, 26, 267, 523, 779)) assertTrue("code $code", isDamage(sqliteError(code)))
    }

    @Test
    fun anIoCodeIsNotDamageEvenWhenItIsAboutCorruption() {
        for (code in listOf(10, 522, 8202, 8458)) assertFalse("code $code", isDamage(sqliteError(code)))
    }

    @Test
    fun damageReportedTogetherWithAReadErrorIsNotProof() {
        assertFalse(isDamage(androidx.sqlite.SQLiteException("Error code: 11", IOException("made up"))))
        assertFalse(isDamage(IllegalStateException(androidx.sqlite.SQLiteException("Error code: 11", sqliteError(10)))))
    }
}
