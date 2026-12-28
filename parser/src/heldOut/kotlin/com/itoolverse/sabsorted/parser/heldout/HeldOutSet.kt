// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.corpus.LabelledSms
import com.itoolverse.sabsorted.parser.fixtures.corpus.numbered

/** Messages kept back to measure the sorting rules. Read the README beside this file first. */
object HeldOutSet {
    val all: List<LabelledSms> =
        numbered(
            "heldout",
            heldOutBanksEnglish + heldOutBanksIndian + heldOutMoney + heldOutOtp + heldOutOrders +
                heldOutOffers + heldOutPeople + heldOutGeneral + heldOutUnsaved + heldOutTraps,
        )
}
