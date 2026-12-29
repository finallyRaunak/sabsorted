// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.parser.sender.senderIdentity

/** What Android stores in place of this phone's number on a picture message it sends. */
internal const val OWN_ADDRESS_TOKEN = "insert-address-token"

private const val COMPARED_DIGITS = 10
private const val INTERNATIONAL_PREFIX = "00"

/** This phone's numbers, each as written in full, with the country code when it is known. */
class OwnNumbers(
    numbers: Collection<String> = emptyList(),
) {
    private val own = numbers.mapNotNull(::read)

    /**
     * Whole numbers are compared when both carry a country code, so that a number of another country is
     * never taken for this phone's. When one of the two has none, the last 10 digits are compared.
     */
    fun isOwn(address: String): Boolean {
        val other = read(address)
        return address.equals(OWN_ADDRESS_TOKEN, ignoreCase = true) ||
            (other != null && own.any { it.isSameAs(other) })
    }

    override fun toString() = "OwnNumbers(content hidden)"

    private class Written(
        val digits: String,
        val hasCountryCode: Boolean,
    ) {
        fun isSameAs(other: Written) =
            if (hasCountryCode && other.hasCountryCode) {
                digits == other.digits
            } else {
                digits.takeLast(COMPARED_DIGITS) == other.digits.takeLast(COMPARED_DIGITS)
            }
    }

    private fun read(number: String): Written? {
        if (lastTen(number) == null) return null
        val digits = checkNotNull(senderIdentity(number)).substringAfter(':')
        return when {
            digits.startsWith("+") -> {
                Written(digits.drop(1), hasCountryCode = true)
            }

            digits.startsWith(INTERNATIONAL_PREFIX) -> {
                Written(digits.removePrefix(INTERNATIONAL_PREFIX), hasCountryCode = true)
            }

            else -> {
                Written(digits, hasCountryCode = false)
            }
        }
    }
}
