// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.money

import com.itoolverse.sabsorted.parser.otp.CodeWord
import com.itoolverse.sabsorted.parser.otp.USE
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

// Three wordings in which a code word asks for no code (RULE-27). Each is a whole shape: what does not
// fit it is read as before.

// Words that ask somebody to type, send or give something.
private val TELLS =
    Phrases(
        "type",
        "submit",
        "provide",
        "send",
        "give",
        "input",
        "reply",
        "required",
        "needed",
        "needs",
        "need",
        "bhejein",
        "bhejo",
        "भेजें",
    )

private const val CARD_NUMBER = "(?:card|कार्ड) (?:ending )?(?:acc|n)"

// `... using card XX3456, auth code 482915`
private val RECEIPT =
    shape(".*$CARD_NUMBER , (?:auth|approval|authorisation|authorization) code (?:: )?n")

// `... using card XX3456 and PIN at ATM on 28 Dec`
private val PIN_AT_TERMINAL =
    shape(
        ".*(?:using|via) (?:(?:your|debit|credit) ){0,2}$CARD_NUMBER (?:and|with) pin(?: at (?:atm|pos))?" +
            "(?: on [0-9]{1,2} [a-z]{3}(?: n)?)?",
    )

// `Keep your PIN safe`, `अपना पिन बदलते रहें`
private val ADVICE =
    shape(
        ".*(?:keep (?:your |the )?(?:pin|password|code) (?:safe|secure|secret)" +
            "|change (?:your )?(?:pin|password) (?:regularly|often|frequently)" +
            "|(?:पिन|पासवर्ड) (?:बदलते रहें|सुरक्षित रखें)" +
            "|(?:pin|password) (?:badalte rahein|safe rakhein|surakshit rakhein))",
    )

// An asking sentence that says to answer with no code.
private val BY_REPLY_OR_CALL = Phrases("reply", "replying", "call", "कॉल")

internal class CodeAsides(
    private val text: MessageText,
    asks: Phrases,
) {
    private val shapes by lazy { text.shapes() }
    private val asking by lazy { sentencesWith(asks) }

    // Somebody is asked to do something with a code, or may be.
    private val used by lazy { USE.isIn(text) }
    private val told by lazy { used || TELLS.isIn(text) }

    // Whether each asking sentence, if there is one, says to answer with no code.
    private val answeredWithoutCode by lazy { sentencesWith(BY_REPLY_OR_CALL).containsAll(asking) }

    /** A receipt number or a PIN typed at a terminal, beside which a card was simply used. */
    fun isFromTheCardUse(word: CodeWord): Boolean {
        val own = shapeOf(word)
        return !told && asking.isEmpty() && (RECEIPT.matches(own) || PIN_AT_TERMINAL.matches(own))
    }

    /** Advice about a PIN or password, in a message that asks for none. */
    fun isAdvice(word: CodeWord): Boolean =
        !word.strong && !used && answeredWithoutCode && ADVICE.matches(shapeOf(word))

    private fun shapeOf(word: CodeWord): String = shapes.getValue(text.words[word.match.first].sentence)

    private fun sentencesWith(phrases: Phrases): Set<Int> =
        phrases
            .all(text)
            .map { text.words[it.first].sentence }
            .toSet()
}
