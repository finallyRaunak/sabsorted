// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.otp

import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.TextFolding

private fun words(list: String): Set<String> = list.split(' ').map(TextFolding::fold).toSet()

private val ACCOUNT_WORDS = words("account a/c acct card खाता")
private val REFERENCE_WORDS = words("order ref txn booking application ticket invoice ऑर्डर reference")
private val GLUED_REFERENCES = words("orderid refno txnid")
private val TRACKING_WORDS = words("pnr awb tracking")
internal val ID_MARKERS = words("id no number आईडी नंबर संख्या")

// With the kinds of RULE-58, the words that make `X code 4821` something else.
private val NAMED_CODES =
    OTHER_CODE_KINDS +
        words(
            "dress qr bar country std isd swift micr item dealer course scheme hsn sac short dial " +
                "vehicle train station tax gift voucher client consumer tracking scrip agent member centre " +
                "center sort flight model batch प्रोमो कूपन कर्मचारी ग्राहक",
        )
private const val PLATE_DISTRICT = 2
private const val PLATE_SERIES = 3
private const val LONGEST_LEAD = 4
private const val PLATE_FIGURES = 4
private val LEAD_WORDS = LINK_WORDS + ID_MARKERS

/** The word before [index] in the same sentence, or across a sentence end that a colon carries over. */
internal fun MessageText.wordBefore(index: Int): String? {
    val previous = words.getOrNull(index - 1) ?: return null
    val carried = previous.sentence == words[index].sentence || ':' in between(index - 1, index)
    return if (carried) previous.text else null
}

/** The numbers that the words before them say are something else: an account, an order, a vehicle. */
internal class LabelledNumbers(
    private val text: MessageText,
    private val hasStrong: Boolean,
) {
    /**
     * The word that `is`, `id`, `no` and `number` lead back to from the code, and what was stepped
     * over on the way.
     */
    private class Lead(
        val at: Int,
        val word: String?,
        val marked: Boolean,
        val stated: Boolean,
    )

    private fun leadOf(code: Candidate): Lead {
        var at = code.first
        var marked = false
        var stated = false
        var word = text.wordBefore(at)
        while (word != null && code.first - at < LONGEST_LEAD && word in LEAD_WORDS) {
            val gap = text.between(at - 1, at)
            marked = marked || word in ID_MARKERS || '#' in gap
            stated = stated || word in LINK_WORDS || ':' in gap
            at--
            word = text.wordBefore(at)
        }
        if (word != null) {
            val gap = text.between(at - 1, at)
            marked = marked || '#' in gap
            stated = stated || ':' in gap
        }
        return Lead(at - 1, word, marked, stated)
    }

    fun excludes(code: Candidate): Boolean =
        isMasked(code) ||
            isVehiclePlate(code) ||
            isAccountNumber(code) ||
            isNumberedReference(code) ||
            isTrackingNumber(code) ||
            isOtherKindOfCode(code)

    private fun isMasked(code: Candidate): Boolean {
        val own = TextFolding.lower(text.words[code.first].cased)
        if (own.startsWith("xx") || own.startsWith("**") || isCrossed(own)) return true
        val previous = text.wordBefore(code.first)
        val gap = if (code.first > 0) text.between(code.first - 1, code.first) else ""
        val ending = previous == "ending" || (previous in ENDING_JOINS && text.wordBefore(code.first - 1) == "ending")
        val starred = "**" in gap && !text.cased.startsWith("**", text.words[code.last].end)
        return ending || starred || (previous != null && previous.all { it == 'x' })
    }

    // `X4821`.
    private fun isCrossed(word: String): Boolean {
        val number = word.trimStart('x')
        return number.length < word.length && number.isNotEmpty() && number.all { it in '0'..'9' }
    }

    // `DL 01 AB 1234`, which rides and deliveries write beside their codes.
    private fun isVehiclePlate(code: Candidate): Boolean {
        val at = code.first
        if (at < PLATE_SERIES || code.value.length != PLATE_FIGURES) return false
        val state = text.words[at - PLATE_SERIES].cased
        val district = text.words[at - PLATE_DISTRICT].text
        val series = text.words[at - 1].cased
        val region = isCapitals(state, PLATE_DISTRICT..PLATE_DISTRICT) && isCapitals(series, 1..PLATE_SERIES)
        return region && district.length <= PLATE_DISTRICT && district.all { it in '0'..'9' }
    }

    private fun isAccountNumber(code: Candidate): Boolean {
        val lead = leadOf(code)
        return lead.word in ACCOUNT_WORDS && !(hasStrong && lead.stated)
    }

    // `order id 4821`, `ref no: 4821`.
    private fun isNumberedReference(code: Candidate): Boolean {
        val lead = leadOf(code)
        return (lead.word in REFERENCE_WORDS && lead.marked) || lead.word in GLUED_REFERENCES
    }

    private fun isTrackingNumber(code: Candidate): Boolean = leadOf(code).word in TRACKING_WORDS

    // `pin code 560001`, `promo code 4821`, `branch code 4821`.
    private fun isOtherKindOfCode(code: Candidate): Boolean {
        val lead = leadOf(code)
        val word = lead.word
        return word == "pincode" || (word in CODE_WORDS && text.namesKind(lead.at, NAMED_CODES))
    }

    /**
     * Where the reference word stands when the code is directly after one, as in `order 4821`, or null.
     * Such a number gives way to any other (RULE-19).
     */
    fun bareReference(code: Candidate): Int? =
        (code.first - 1).takeIf { text.wordBefore(code.first) in REFERENCE_WORDS }

    private companion object {
        val ENDING_JOINS = words("with in")
        val CODE_WORDS = words("code codes कोड")
    }
}

private fun isCapitals(
    word: String,
    length: IntRange,
): Boolean = word.length in length && word.all { it in 'A'..'Z' }
