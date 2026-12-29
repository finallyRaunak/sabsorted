// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import org.junit.Rule
import org.junit.Test

class DeathWhileMovingBesideTest {
    @get:Rule val app = KeeperFixture(flush = false)

    @Test
    fun aDeathWhileTheFilesBesideAreMovedLosesNoneOfThem() {
        app.atEveryStepOfSettingAside {
            app.userFile.writeBytes(ByteArray(0))
            listOf("user.db", "user.db-journal", "user.db-wal", "user.db-shm").associateWith { file ->
                if (file != "user.db") app.folder.resolve(file).writeText("made up $file")
                app.folder.resolve(file).readBytes()
            }
        }
    }
}
