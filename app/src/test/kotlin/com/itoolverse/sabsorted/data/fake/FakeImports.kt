// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.repository.ImportController

/** Records that the import was asked for; a test runs it itself. */
class FakeImports : ImportController {
    var starts = 0

    override fun start() {
        starts++
    }

    override fun resumeNow() = error("not asked for at a start")

    override fun stop() = error("not asked for at a start")
}
