// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

import com.itoolverse.sabsorted.parser.neverThrowing

/** Work that is done at most once. A caller that comes while it is running waits for it. */
internal class Once(
    work: () -> Unit,
) {
    private val done =
        lazy {
            neverThrowing({ false }) {
                work()
                true
            }
        }

    fun run() {
        done.value
    }
}
