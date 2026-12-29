// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a SIM says of its country. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import java.util.Locale

private const val HOME_COUNTRY = "IN"
private const val COUNTRY_LETTERS = 2

/** Two capital letters, or null when [iso] names no country. */
internal fun countryCodeOf(iso: String?): String? =
    iso
        ?.trim()
        ?.uppercase(Locale.ROOT)
        ?.takeIf { code -> code.length == COUNTRY_LETTERS && code.all { it in 'A'..'Z' } }

/** [isos] holds the country of each SIM, and is null when the SIMs cannot be asked about. */
internal fun anyAbroadOf(isos: List<String?>?): Boolean? =
    isos?.any { iso -> countryCodeOf(iso).let { it != null && it != HOME_COUNTRY } }
