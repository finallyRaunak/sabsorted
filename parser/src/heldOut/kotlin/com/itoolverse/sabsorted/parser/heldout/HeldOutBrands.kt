// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.heldout

import com.itoolverse.sabsorted.parser.fixtures.corpus.Brand
import com.itoolverse.sabsorted.parser.fixtures.corpus.BrandList
import com.itoolverse.sabsorted.parser.fixtures.corpus.MadeUpBrands

/** The shared brands and those that only the held-out set uses. All are invented. */
val heldOutBrands: BrandList =
    MadeUpBrands.list +
        BrandList(
            banks =
                listOf(
                    Brand("DMHARB", listOf("Harbourlight Bank", "Harbourlight")),
                    Brand("DMVOAK", listOf("Velvetoak Bank", "Velvetoak")),
                    Brand("DMSUNM", listOf("Sunmeadow Bank", "Sunmeadow")),
                    Brand("DMIRNW", listOf("आयरनविलो बैंक", "आयरनविलो", "Ironwillow")),
                ),
            people = listOf("Daily Deal Stores Demo", "Sale Point Demo"),
        )
