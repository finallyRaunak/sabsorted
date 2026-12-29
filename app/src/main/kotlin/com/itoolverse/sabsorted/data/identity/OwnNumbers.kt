// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.identity

import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.sender.senderIdentity

/** What Android stores in place of this phone's number on a picture message it sends. */
internal const val OWN_ADDRESS_TOKEN = "insert-address-token"

private const val COMPARED_DIGITS = 10
private const val INTERNATIONAL_PREFIX = "00"

/** Up to this many addresses of a message, two of them are also taken as this phone's, for its two SIMs. */
private const val PAIRS_UP_TO = 8

/**
 * This phone's numbers, each as written in full, with the country code when it is known.
 *
 * [earlier] holds the sets that were this phone's numbers before. Only [numbers] count as own, and new prints
 * are made by them; a stored print may also have been made by an earlier set, or with no number known.
 */
class OwnNumbers(
    numbers: Collection<String> = emptyList(),
    earlier: Collection<Collection<String>> = emptyList(),
    /** The numbers could not be read, so that any of a message's addresses may be one of them. */
    val isUnknown: Boolean = false,
) {
    private val own = numbers.mapNotNull(::read)
    private val former by lazy { earlier.map { OwnNumbers(it) } + OwnNumbers() }

    /** This set, then each former one that leaves out other addresses of [message]: only those read it anew. */
    internal fun setsFor(message: StoredMessage): Sequence<OwnNumbers> =
        sequence {
            yield(this@OwnNumbers)
            val tried = mutableSetOf(leftOut(message))
            val others = if (isUnknown) takenFrom(message) else former.asSequence()
            others.forEach { if (tried.add(it.leftOut(message))) yield(it) }
        }

    // Each address alone, one try for each, and for a message with few also each two of them. A print holds
    // every other address, the date and the content, so one that fits is of this message.
    private fun takenFrom(message: StoredMessage): Sequence<OwnNumbers> {
        val addresses = message.parties.map { it.address }.distinct()
        val alone = addresses.asSequence().map { OwnNumbers(listOf(it)) }
        if (addresses.size > PAIRS_UP_TO) return alone
        return alone +
            addresses.indices.asSequence().flatMap { first ->
                addresses.drop(first + 1).asSequence().map { OwnNumbers(listOf(addresses[first], it)) }
            }
    }

    private fun leftOut(message: StoredMessage) = message.parties.map { isOwn(it.address) }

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
