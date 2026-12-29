// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The warnings of RULE-41 and RULE-42. A warning never moves or hides a message.
// The mark of RULE-40 is given beside them, by the sorter.

package com.itoolverse.sabsorted.parser.spam

import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.SenderFacts
import com.itoolverse.sabsorted.parser.SenderKind
import com.itoolverse.sabsorted.parser.SpamFinding
import com.itoolverse.sabsorted.parser.Warning
import com.itoolverse.sabsorted.parser.money.Movement
import com.itoolverse.sabsorted.parser.text.Link
import com.itoolverse.sabsorted.parser.text.MessageText
import com.itoolverse.sabsorted.parser.text.Phrases

private val INSTITUTION = Phrases("dear customer", "your bank", "प्रिय ग्राहक", "priya grahak")

// `your account` and the like, with a bank's name between: `आपका कॉपरकाइट बैंक खाता`.
private val OWNED =
    mapOf(
        "your" to setOf("account", "a/c", "card", "kyc"),
        "आपका" to setOf("खाता"),
        "aapka" to setOf("account", "khata"),
    )

// Other spellings. A shop writes them of its khata, so a threat alone, with no link, warns of nothing.
private val OWNED_ELSEWHERE =
    mapOf(
        "आपका" to setOf("अकाउंट"),
        "apka" to setOf("account", "khata"),
    )
private const val OWNED_GAP = 2

private val SECRETS = Phrases("otp", "pin", "cvv", "password", "ओटीपी", "पिन", "पासवर्ड", "सीवीवी")
private val BRAND_SECRETS =
    Phrases("pin", "cvv", "password", "card number", "card no", "कार्ड नंबर", "पिन", "पासवर्ड", "सीवीवी")

// `पिन कोड` is a postal code and no secret.
private val POSTAL = Phrases("पिन कोड")
private val ASKING = Phrases("share", "send", "tell", "भेज~", "बता~", "bata~")
private const val ASKING_REACH = 4

// `never share`, `किसी को न बताएं`, `share mat karein`: a warning not to tell is no request.
private val DENIALS = setOf("not", "never", "dont", "mat", "मत", "न", "ना", "na", "नहीं", "nahi")
private val DENIALS_AFTER = setOf("mat", "मत")
private const val DENIAL_REACH = 3

internal class WarningInput(
    val kind: SenderKind,
    val facts: SenderFacts,
    val movement: Movement?,
    val pattern: SpamFinding?,
    val namesBrand: Boolean,
)

internal fun findWarnings(
    text: MessageText,
    links: List<Link>,
    input: WarningInput,
): Set<Warning> {
    val mismatch = isSenderMismatch(text, links.isNotEmpty(), input)
    val shortenerCounts = input.kind != SenderKind.BUSINESS_HEADER && !isContact(input.facts)
    val suspicious =
        links.isNotEmpty() &&
            (
                mismatch ||
                    input.pattern != null ||
                    links.any(::isOddLink) ||
                    (shortenerCounts && links.any(::isShortenedLink))
            )
    return buildSet {
        if (suspicious) add(Warning.SUSPICIOUS_LINK)
        if (mismatch) add(Warning.SENDER_MISMATCH)
    }
}

private fun isContact(facts: SenderFacts): Boolean = facts.savedContact == Known.YES || facts.nearContact == Known.YES

// RULE-41 asks for "not a contact, never written to", not for that to be known: a warning hides nothing.
private fun isSenderMismatch(
    text: MessageText,
    hasLink: Boolean,
    input: WarningInput,
): Boolean {
    val stranger =
        input.kind == SenderKind.PHONE_NUMBER && !isContact(input.facts) && input.facts.wroteTo != Known.YES
    if (!stranger) return false
    val dealt = hasLink || input.movement != null || asksFor(text, SECRETS)
    val asInstitution =
        ((INSTITUTION.isIn(text) || names(text, OWNED)) && (dealt || hasThreatWord(text))) ||
            (names(text, OWNED_ELSEWHERE) && dealt)
    val asBrand = input.namesBrand && (hasLink || asksFor(text, BRAND_SECRETS))
    return asInstitution || asBrand
}

private fun names(
    text: MessageText,
    owned: Map<String, Set<String>>,
): Boolean =
    text.words.indices.any { at ->
        val things = owned[text.words[at].text].orEmpty()
        (at + 1..at + OWNED_GAP + 1).any {
            val word = text.words.getOrNull(it)
            word != null && word.sentence == text.words[at].sentence && word.text in things
        }
    }

// Whether a word of asking stands near one of the secrets, in the same sentence.
private fun asksFor(
    text: MessageText,
    secrets: Phrases,
): Boolean {
    val asking =
        ASKING
            .all(text)
            .filterNot { isDenied(text, it.first) }
            .map { it.first }
            .toSet()
    val postal = POSTAL.all(text).map { it.first }.toSet()
    return secrets.all(text).filterNot { it.first in postal }.any { secret ->
        (secret.first - ASKING_REACH - 1..secret.last + ASKING_REACH + 1).any {
            it in asking && text.words[it].sentence == text.words[secret.first].sentence
        }
    }
}

private fun isDenied(
    text: MessageText,
    verb: Int,
): Boolean {
    fun word(at: Int) =
        text.words
            .getOrNull(at)
            ?.takeIf { it.sentence == text.words[verb].sentence }
            ?.text

    val before =
        (verb - DENIAL_REACH until verb).any { at ->
            val word = word(at)
            word != null && (word in DENIALS || word.endsWith("n't"))
        }
    return before || word(verb + 1) in DENIALS_AFTER
}
