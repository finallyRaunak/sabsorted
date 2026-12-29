// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.db.GuardedDriver
import com.itoolverse.sabsorted.data.db.openDerived
import com.itoolverse.sabsorted.data.db.openUser
import org.junit.rules.ExternalResource
import org.junit.rules.TemporaryFolder
import java.io.File

/** Both databases on files of their own, gone after the test. [driver] lets a test watch or break them. */
class TestDatabases(
    private val driver: () -> SQLiteDriver = { GuardedDriver(BundledSQLiteDriver()) },
) : ExternalResource() {
    private val folder = TemporaryFolder()

    val derivedFile: File get() = folder.root.resolve("derived.db")
    val userFile: File get() = folder.root.resolve("user.db")

    private val derivedOpened = lazy { openDerived(derivedFile.path, driver()) }
    private val userOpened = lazy { openUser(userFile.path, driver()) }

    val derived get() = derivedOpened.value
    val user get() = userOpened.value

    override fun before() = folder.create()

    override fun after() {
        if (derivedOpened.isInitialized()) derived.close()
        if (userOpened.isInitialized()) user.close()
        folder.delete()
    }
}
